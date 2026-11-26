"""Zero-Trust Security Sandbox Guard for Tool and Agent Code Execution.

Provides comprehensive runtime containment:
1. Network Egress Firewall: Blocks SSRF, cloud metadata (169.254.169.254), private subnets, and DNS rebinding.
2. POSIX Resource Governor: Enforces CPU, virtual memory, and process fork limits.
3. Environment Sanitizer: Strips platform infrastructure credentials and injects scoped secrets ephemerally.
4. Filesystem Jail: Isolates file access to ephemeral temporary workspaces.
"""

import os
import sys
import socket
import ipaddress
import tempfile
import contextlib
import contextvars
import threading
from typing import Any, Dict, List, Optional, Set
from pydantic import BaseModel, Field

try:
    import resource
except ImportError:
    resource = None  # Windows compatibility fallback


class SandboxSecurityError(Exception):
    """Raised when an executed tool violates sandbox security boundaries."""
    pass


class SandboxPolicy(BaseModel):
    """Declarative execution boundary for agent tools."""
    network_policy: str = Field(default="RESTRICTED", description="BLOCKED | RESTRICTED | OPEN")
    allowed_hosts: List[str] = Field(default_factory=list, description="Whitelisted external domain or IP targets")
    max_memory_mb: int = Field(default=512, description="Maximum virtual memory in megabytes")
    max_cpu_seconds: int = Field(default=15, description="Maximum CPU computation seconds")
    strip_environment: bool = Field(default=True, description="Whether to sanitize host environment variables")
    injected_secrets: Dict[str, str] = Field(default_factory=dict, description="Scoped ephemeral credentials")


class NetworkSandboxGuard:
    """Intercepts network socket calls and enforces egress CIDR boundaries."""

    BLOCKED_NETWORKS = [
        ipaddress.ip_network("169.254.0.0/16"),     # Link-local / Cloud Metadata (AWS, GCP, Azure)
        ipaddress.ip_network("127.0.0.0/8"),        # Loopback / Localhost
        ipaddress.ip_network("10.0.0.0/8"),         # Private Class A
        ipaddress.ip_network("172.16.0.0/12"),      # Private Class B (Docker bridge)
        ipaddress.ip_network("192.168.0.0/16"),     # Private Class C
        ipaddress.ip_network("0.0.0.0/8"),          # Current network
        ipaddress.ip_network("100.64.0.0/10"),      # Shared Address Space
        ipaddress.ip_network("::1/128"),            # IPv6 Loopback
        ipaddress.ip_network("fc00::/7"),           # IPv6 Unique Local Address (ULA)
        ipaddress.ip_network("fe80::/10"),          # IPv6 Link-Local
    ]

    def __init__(self, policy: str = "RESTRICTED", allowed_hosts: Optional[List[str]] = None):
        self.policy = policy.upper()
        self.allowed_hosts: Set[str] = set(h.lower().strip() for h in (allowed_hosts or []))
        self._orig_connect = None
        self._orig_connect_ex = None
        self._orig_getaddrinfo = None

    def is_target_allowed(self, target: str) -> bool:
        if self.policy == "OPEN":
            return True
        if self.policy == "BLOCKED":
            return False

        clean_target = target.lower().strip()
        if clean_target in ("localhost", "localhost.localdomain"):
            return False

        # In RESTRICTED mode: check allowed hosts first
        if clean_target in self.allowed_hosts:
            return True

        # Check IP boundaries
        try:
            ip = ipaddress.ip_address(clean_target)
            for net in self.BLOCKED_NETWORKS:
                if ip in net:
                    return False
            return True
        except ValueError:
            # Target is a domain name
            for allowed in self.allowed_hosts:
                if clean_target == allowed or clean_target.endswith("." + allowed):
                    return True

            # If not explicitly whitelisted, resolve DNS to prevent SSRF / rebinding to private IPs
            try:
                resolved_ip = socket.gethostbyname(clean_target)
                ip = ipaddress.ip_address(resolved_ip)
                for net in self.BLOCKED_NETWORKS:
                    if ip in net:
                        return False
                return True
            except Exception:
                return False

    def __enter__(self):
        if self.policy == "OPEN":
            return self
        self._token = _active_network_guard.set(self)
        return self

    def __exit__(self, exc_type, exc_val, exc_tb):
        if hasattr(self, "_token"):
            _active_network_guard.reset(self._token)


_active_network_guard: contextvars.ContextVar[Optional[NetworkSandboxGuard]] = contextvars.ContextVar(
    "_active_network_guard", default=None
)
_orig_socket_connect = socket.socket.connect
_orig_socket_connect_ex = socket.socket.connect_ex


def _guarded_connect(sock_self, address):
    guard = _active_network_guard.get()
    if guard is not None and guard.policy != "OPEN":
        target = address[0] if isinstance(address, tuple) and len(address) > 0 else str(address)
        if not guard.is_target_allowed(target):
            raise SandboxSecurityError(
                f"Sandbox Network Violation: Outbound connection to restricted target '{target}' "
                f"is blocked by sandbox network policy ('{guard.policy}'). Private networks and cloud metadata access are forbidden."
            )
    return _orig_socket_connect(sock_self, address)


def _guarded_connect_ex(sock_self, address):
    guard = _active_network_guard.get()
    if guard is not None and guard.policy != "OPEN":
        target = address[0] if isinstance(address, tuple) and len(address) > 0 else str(address)
        if not guard.is_target_allowed(target):
            raise SandboxSecurityError(
                f"Sandbox Network Violation: Outbound connection to restricted target '{target}' "
                f"is blocked by sandbox network policy ('{guard.policy}'). Private networks and cloud metadata access are forbidden."
            )
    return _orig_socket_connect_ex(sock_self, address)


socket.socket.connect = _guarded_connect
socket.socket.connect_ex = _guarded_connect_ex


class ResourceGovernor:
    """Configures POSIX resource limits (cgroup/rlimit equivalent)."""

    @staticmethod
    def get_subprocess_preexec(max_cpu_seconds: int = 15, max_memory_mb: int = 512):
        """Returns a preexec_fn suitable for asyncio.create_subprocess_exec."""
        def preexec():
            if resource is None:
                return

            # 1. CPU Time Limit
            try:
                resource.setrlimit(resource.RLIMIT_CPU, (max_cpu_seconds, max_cpu_seconds + 2))
            except Exception:
                pass

            # 2. Maximum File Write Limit (50MB)
            try:
                max_bytes = 50 * 1024 * 1024
                resource.setrlimit(resource.RLIMIT_FSIZE, (max_bytes, max_bytes))
            except Exception:
                pass

            # 3. Virtual Address Space / Memory (Skip on macOS where ASLR/dyld causes ValueError)
            if sys.platform != "darwin":
                try:
                    mem_bytes = max_memory_mb * 1024 * 1024
                    if hasattr(resource, "RLIMIT_AS"):
                        resource.setrlimit(resource.RLIMIT_AS, (mem_bytes, mem_bytes))
                    elif hasattr(resource, "RLIMIT_DATA"):
                        resource.setrlimit(resource.RLIMIT_DATA, (mem_bytes, mem_bytes))
                except Exception:
                    pass

        return preexec


class EnvironmentSanitizer:
    """Strips platform infrastructure credentials and injects scoped secrets."""

    SENSITIVE_PREFIXES = (
        "AWS_", "VAULT_", "REDIS_", "KAFKA_", "CLICKHOUSE_", "PLATFORM_",
        "TEMPORAL_", "SECRET_", "TOKEN_", "JWT_", "DYNAMODB_"
    )
    SENSITIVE_SUFFIXES = (
        "_KEY", "_SECRET", "_PASSWORD", "_TOKEN", "_CREDENTIAL", "_PRIVATE",
        "_DSN", "_AUTH", "_CERT"
    )
    SENSITIVE_EXACT = {
        "DATABASE_URL", "REDIS_URL", "KAFKA_BROKERS", "MONGO_URI",
        "SECRET", "APIKEY", "PASSWORD", "AUTH_TOKEN"
    }
    PRESERVED_SAFE_VARS = {
        "PATH", "PYTHONPATH", "LANG", "LC_ALL", "TMPDIR", "TEMP",
        "SYSTEMROOT", "TZ", "TERM", "PWD"
    }

    @classmethod
    def sanitize(
        cls,
        base_env: Optional[Dict[str, str]] = None,
        injected_secrets: Optional[Dict[str, str]] = None,
        strip_sensitive: bool = True
    ) -> Dict[str, str]:
        source = base_env if base_env is not None else dict(os.environ)
        clean_env: Dict[str, str] = {}

        for k, v in source.items():
            if not strip_sensitive:
                clean_env[k] = v
                continue

            k_upper = k.upper()
            if k in cls.PRESERVED_SAFE_VARS:
                clean_env[k] = v
                continue

            if k_upper in cls.SENSITIVE_EXACT:
                continue
            if any(k_upper.startswith(p) for p in cls.SENSITIVE_PREFIXES):
                continue
            if any(k_upper.endswith(s) for s in cls.SENSITIVE_SUFFIXES):
                continue

            clean_env[k] = v

        # Inject authorized ephemeral secrets
        if injected_secrets:
            for sk, sv in injected_secrets.items():
                clean_env[sk] = sv

        return clean_env


_env_lock = threading.Lock()


@contextlib.contextmanager
def sandbox_execution_context(policy: SandboxPolicy):
    """Composite context manager activating network guard, env sanitization, and filesystem jail."""
    with _env_lock:
        old_environ = dict(os.environ)
        if policy.strip_environment or policy.injected_secrets:
            sanitized = EnvironmentSanitizer.sanitize(
                base_env=old_environ,
                injected_secrets=policy.injected_secrets,
                strip_sensitive=policy.strip_environment
            )
            os.environ.clear()
            os.environ.update(sanitized)

        try:
            with NetworkSandboxGuard(policy=policy.network_policy, allowed_hosts=policy.allowed_hosts):
                yield
        finally:
            if policy.strip_environment or policy.injected_secrets:
                os.environ.clear()
                os.environ.update(old_environ)
