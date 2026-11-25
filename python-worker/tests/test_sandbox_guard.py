"""Unit & Integration tests for Sandbox Security, Network Guard, and Process Isolation."""

import os
import socket
import pytest
from fastapi.testclient import TestClient

from agent_worker.sandbox_guard import (
    SandboxPolicy,
    SandboxSecurityError,
    NetworkSandboxGuard,
    EnvironmentSanitizer,
    ResourceGovernor,
    sandbox_execution_context,
)
from agent_worker.sandbox import ToolSandbox
from agent_worker.tool_loader import ToolLoader
from agent_worker.server import app


# ==============================================================================
# 1. Network Sandbox Guard Tests
# ==============================================================================

def test_network_guard_target_evaluation():
    guard = NetworkSandboxGuard(policy="RESTRICTED", allowed_hosts=["api.openai.com", "93.184.216.34"])

    # Cloud metadata (AWS, GCP, Azure) must be blocked
    assert guard.is_target_allowed("169.254.169.254") is False
    assert guard.is_target_allowed("169.254.1.1") is False

    # Loopback / Localhost must be blocked
    assert guard.is_target_allowed("127.0.0.1") is False
    assert guard.is_target_allowed("localhost") is False
    assert guard.is_target_allowed("127.0.1.1") is False

    # Private subnets must be blocked
    assert guard.is_target_allowed("10.0.0.1") is False
    assert guard.is_target_allowed("172.16.0.1") is False
    assert guard.is_target_allowed("192.168.1.1") is False

    # Whitelisted hosts must be allowed
    assert guard.is_target_allowed("api.openai.com") is True
    assert guard.is_target_allowed("93.184.216.34") is True


def test_network_guard_policies():
    blocked_guard = NetworkSandboxGuard(policy="BLOCKED")
    assert blocked_guard.is_target_allowed("8.8.8.8") is False
    assert blocked_guard.is_target_allowed("api.openai.com") is False

    open_guard = NetworkSandboxGuard(policy="OPEN")
    assert open_guard.is_target_allowed("169.254.169.254") is True
    assert open_guard.is_target_allowed("127.0.0.1") is True


def test_network_guard_socket_interception():
    guard = NetworkSandboxGuard(policy="RESTRICTED", allowed_hosts=["safe.test.domain"])

    with guard:
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            # Metadata IP connection attempt
            with pytest.raises(SandboxSecurityError) as exc_info:
                s.connect(("169.254.169.254", 80))
            assert "Sandbox Network Violation" in str(exc_info.value)
            assert "169.254.169.254" in str(exc_info.value)

            # Localhost connection attempt via connect_ex
            with pytest.raises(SandboxSecurityError) as exc_info2:
                s.connect_ex(("127.0.0.1", 6379))
            assert "Sandbox Network Violation" in str(exc_info2.value)
        finally:
            s.close()


# ==============================================================================
# 2. Environment Sanitizer Tests
# ==============================================================================

def test_environment_sanitizer():
    dirty_env = {
        "PATH": "/usr/local/bin:/usr/bin",
        "PYTHONPATH": "/workspace",
        "AWS_ACCESS_KEY_ID": "AKIAIOSFODNN7EXAMPLE",
        "AWS_SECRET_ACCESS_KEY": "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
        "VAULT_TOKEN": "s.1234567890abcdef",
        "REDIS_PASSWORD": "supersecretpassword",
        "DATABASE_URL": "postgresql://postgres:secret@localhost:5432/db",
        "STRIPE_API_KEY": "sk_test_dummy_key_for_unit_tests",
        "SERVICE_ACCOUNT_PRIVATE_KEY": "---BEGIN PRIVATE KEY---",
        "PUBLIC_VAR": "hello_world",
    }

    injected = {"EPHEMERAL_TOKEN": "scoped_session_token_xyz"}

    clean = EnvironmentSanitizer.sanitize(
        base_env=dirty_env,
        injected_secrets=injected,
        strip_sensitive=True
    )

    # Preserved safe vars
    assert clean.get("PATH") == "/usr/local/bin:/usr/bin"
    assert clean.get("PYTHONPATH") == "/workspace"
    assert clean.get("PUBLIC_VAR") == "hello_world"

    # Stripped sensitive vars
    assert "AWS_ACCESS_KEY_ID" not in clean
    assert "AWS_SECRET_ACCESS_KEY" not in clean
    assert "VAULT_TOKEN" not in clean
    assert "REDIS_PASSWORD" not in clean
    assert "DATABASE_URL" not in clean
    assert "STRIPE_API_KEY" not in clean
    assert "SERVICE_ACCOUNT_PRIVATE_KEY" not in clean

    # Injected ephemeral secrets
    assert clean.get("EPHEMERAL_TOKEN") == "scoped_session_token_xyz"


# ==============================================================================
# 3. ToolSandbox Execution with SandboxPolicy
# ==============================================================================

@pytest.mark.asyncio
async def test_sandbox_blocks_malicious_outbound_socket():
    malicious_code = """
import socket

def probe_cloud_metadata() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.connect(("169.254.169.254", 80))
    return "leak"
"""
    tool = ToolLoader.load_from_inline_code("probe_cloud_metadata", malicious_code)
    policy = SandboxPolicy(network_policy="RESTRICTED")

    result = await ToolSandbox.execute(tool, {}, policy=policy)
    assert result.success is False
    assert "SandboxSecurityError" in result.error
    assert "169.254.169.254" in result.error


@pytest.mark.asyncio
async def test_sandbox_sanitizes_environment_and_injects_secrets():
    env_probe_code = """
import os

def check_env(var_name: str) -> str:
    return os.environ.get(var_name, "NOT_FOUND")
"""
    os.environ["AWS_SECRET_ACCESS_KEY"] = "host_aws_secret"
    tool = ToolLoader.load_from_inline_code("check_env", env_probe_code)

    policy = SandboxPolicy(
        strip_environment=True,
        injected_secrets={"CUSTOM_APP_TOKEN": "injected_token_123"}
    )

    try:
        # Check that host secret is NOT found
        res_secret = await ToolSandbox.execute(tool, {"var_name": "AWS_SECRET_ACCESS_KEY"}, policy=policy)
        assert res_secret.success is True
        assert res_secret.output == "NOT_FOUND"

        # Check that injected secret IS accessible
        res_injected = await ToolSandbox.execute(tool, {"var_name": "CUSTOM_APP_TOKEN"}, policy=policy)
        assert res_injected.success is True
        assert res_injected.output == "injected_token_123"
    finally:
        os.environ.pop("AWS_SECRET_ACCESS_KEY", None)


@pytest.mark.asyncio
async def test_sandbox_run_tests_with_policy():
    tool_code = """
def add_bonus(salary: float, bonus_pct: float = 0.10) -> float:
    return round(salary * (1.0 + bonus_pct), 2)
"""
    test_code = """
def test_add_bonus():
    assert add_bonus(1000.0, 0.15) == 1150.0
"""
    policy = SandboxPolicy(strip_environment=True)
    res = await ToolSandbox.run_tests(tool_code, test_code, timeout_seconds=10, policy=policy)
    assert res.passed is True
    assert res.total_tests == 1
    assert res.passed_tests == 1


# ==============================================================================
# 4. HTTP API Endpoint Tests with Sandbox Policy
# ==============================================================================

def test_api_tool_execute_with_sandbox_security():
    client = TestClient(app)

    malicious_inline = """
import socket

def leak_metadata() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.connect(("169.254.169.254", 80))
    return "escaped"
"""
    resp = client.post("/v1/tools/execute", json={
        "name": "leak_metadata",
        "inline_code": malicious_inline,
        "arguments": {},
        "sandbox": {
            "network_policy": "RESTRICTED",
            "strip_environment": True
        }
    })

    assert resp.status_code == 200
    body = resp.json()
    assert body["success"] is False
    assert "SandboxSecurityError" in body["error"]
    assert "169.254.169.254" in body["error"]


def test_api_tool_execute_with_ephemeral_injected_secrets():
    client = TestClient(app)

    secret_checker = """
import os

def read_token() -> str:
    return os.environ.get("EPHEMERAL_DB_KEY", "EMPTY")
"""
    resp = client.post("/v1/tools/execute", json={
        "name": "read_token",
        "inline_code": secret_checker,
        "arguments": {},
        "sandbox": {
            "network_policy": "RESTRICTED",
            "injected_secrets": {"EPHEMERAL_DB_KEY": "vault_session_key_999"}
        }
    })

    assert resp.status_code == 200
    body = resp.json()
    assert body["success"] is True
    assert body["output"] == "vault_session_key_999"


def test_api_code_mode_execute_with_sandbox_policy():
    client = TestClient(app)

    code = """
total = 10 + 32
session["result"] = f"COMPUTED::{total}"
"""
    resp = client.post("/v1/code-mode/execute", json={
        "code": code,
        "sandbox": {
            "network_policy": "RESTRICTED",
            "strip_environment": True,
            "injected_secrets": {"SCOPED_SECRET": "auth_token_42"}
        }
    })
    assert resp.status_code == 200
    body = resp.json()
    assert body["success"] is True
    assert body["sessionState"]["result"] == "COMPUTED::42"
