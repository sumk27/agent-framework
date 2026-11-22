"""Worker-side Hook Middleware for PreTool and PostTool Interception.

Provides local, low-latency evaluation of security invariants, parameter bounds,
destructive command prevention, and secret/PII redaction before and after tool execution.
"""

from enum import Enum
import re
from typing import Any, Dict, List, Optional
from pydantic import BaseModel, Field


class HookAction(str, Enum):
    ALLOW = "ALLOW"
    DENY = "DENY"
    REWRITE = "REWRITE"
    REQUIRE_APPROVAL = "REQUIRE_APPROVAL"


class PreToolResult(BaseModel):
    action: HookAction = HookAction.ALLOW
    reason: Optional[str] = None
    arguments: Dict[str, Any] = Field(default_factory=dict)


class PostToolResult(BaseModel):
    output: Any
    redacted_count: int = 0
    redacted_types: List[str] = Field(default_factory=list)


# Standard credential and secret redaction regex patterns
DEFAULT_SECRET_PATTERNS = [
    ("OPENAI_KEY", re.compile(r"sk-[a-zA-Z0-9_\-]{20,}")),
    ("BEARER_TOKEN", re.compile(r"Bearer\s+[a-zA-Z0-9_\-\.]{20,}", re.IGNORECASE)),
    ("AWS_KEY", re.compile(r"AKIA[0-9A-Z]{16}")),
    ("PRIVATE_KEY", re.compile(r"-----BEGIN (?:RSA |EC )?PRIVATE KEY-----[\s\S]+?-----END (?:RSA |EC )?PRIVATE KEY-----")),
    ("PASSWORD_FIELD", re.compile(r"(?:password|passwd|secret|api_key|token)[\"']?\s*[:=]\s*[\"']([^\"']+)[\"']", re.IGNORECASE)),
]

# Destructive command patterns blocked by PreTool safety checks
DANGEROUS_COMMAND_PATTERNS = [
    re.compile(r"\brm\s+-[rRfF]{1,3}\s+[/~]"),
    re.compile(r"\bmkfs(\.\w+)?\b"),
    re.compile(r"\bdd\s+if="),
    re.compile(r"\bshutdown\b"),
    re.compile(r"\breboot\b"),
    re.compile(r":\(\)\s*\{\s*:\s*\|\s*:\s*&\s*\}\s*;\s*:"), # fork bomb
    re.compile(r"\bDROP\s+(TABLE|DATABASE)\b", re.IGNORECASE),
    re.compile(r"\bTRUNCATE\s+TABLE\b", re.IGNORECASE),
]


class WorkerHookMiddleware:
    """Evaluates PreTool and PostTool hook policies inside the Python execution worker."""

    @classmethod
    def evaluate_pre_tool(
        cls,
        tool_name: str,
        arguments: Dict[str, Any],
        hooks_config: Optional[Dict[str, Any]] = None,
    ) -> PreToolResult:
        """Evaluates PreTool policies before dispatching to sandbox."""
        config = hooks_config or {}

        # 1. Denied tools list
        denied_tools = set(config.get("denied_tools", []))
        if tool_name in denied_tools:
            return PreToolResult(
                action=HookAction.DENY,
                reason=f"Tool '{tool_name}' is explicitly denied by worker security policy.",
                arguments=arguments,
            )

        # 2. Check for dangerous command injections in all string arguments
        for k, v in arguments.items():
            if isinstance(v, str):
                for pattern in DANGEROUS_COMMAND_PATTERNS:
                    if pattern.search(v):
                        return PreToolResult(
                            action=HookAction.DENY,
                            reason=f"Argument '{k}' contained dangerous command pattern: {pattern.pattern}",
                            arguments=arguments,
                        )

        # 3. Argument boundary / validation checks
        validation_rules = config.get("argument_bounds", {})
        rewritten_args = dict(arguments)
        is_rewritten = False

        for field, rule in validation_rules.items():
            if field in rewritten_args:
                val = rewritten_args[field]
                # Numeric bounds
                if isinstance(val, (int, float)):
                    if "min" in rule and val < rule["min"]:
                        rewritten_args[field] = rule["min"]
                        is_rewritten = True
                    elif "max" in rule and val > rule["max"]:
                        rewritten_args[field] = rule["max"]
                        is_rewritten = True
                # String bounds (e.g. max length)
                elif isinstance(val, str) and "max_length" in rule:
                    if len(val) > rule["max_length"]:
                        rewritten_args[field] = val[: rule["max_length"]]
                        is_rewritten = True

        if is_rewritten:
            return PreToolResult(
                action=HookAction.REWRITE,
                reason="Arguments adjusted to comply with bounds policy.",
                arguments=rewritten_args,
            )

        return PreToolResult(action=HookAction.ALLOW, arguments=arguments)

    @classmethod
    def evaluate_post_tool(
        cls,
        tool_name: str,
        output: Any,
        hooks_config: Optional[Dict[str, Any]] = None,
    ) -> PostToolResult:
        """Sanitizes tool output, scrubs secrets, and enforces size boundaries."""
        config = hooks_config or {}
        max_length = config.get("max_output_length", 100_000)

        redacted_count = 0
        redacted_types = []

        def sanitize_string(text: str) -> str:
            nonlocal redacted_count
            sanitized = text
            for name, pattern in DEFAULT_SECRET_PATTERNS:
                matches = list(pattern.finditer(sanitized))
                if matches:
                    redacted_count += len(matches)
                    if name not in redacted_types:
                        redacted_types.append(name)
                    sanitized = pattern.sub(f"[REDACTED_{name}]", sanitized)
            if len(sanitized) > max_length:
                sanitized = sanitized[:max_length] + f"\n... [Truncated by WorkerHook: max {max_length} chars]"
            return sanitized

        def sanitize_recursive(val: Any) -> Any:
            if isinstance(val, str):
                return sanitize_string(val)
            elif isinstance(val, dict):
                return {k: sanitize_recursive(v) for k, v in val.items()}
            elif isinstance(val, list):
                return [sanitize_recursive(item) for item in val]
            return val

        cleaned_output = sanitize_recursive(output)
        return PostToolResult(
            output=cleaned_output,
            redacted_count=redacted_count,
            redacted_types=redacted_types,
        )
