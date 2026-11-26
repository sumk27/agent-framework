"""In-Sandbox MCP SDK Bridge and Code-Mode Execution Runtime.

Enables sandboxed Python code to import and call external MCP tools natively
via `mcp.<service>.<tool>(**kwargs)`, with execution journal memoization,
idempotent resume after approval, and runtime exception state capture.
"""

import asyncio
import io
import json
import sys
import time
import traceback
from typing import Any, Callable, Dict, List, Optional, Set, Tuple

from agent_worker.mcp_client import MCPClient, AuthChallengeException
from agent_worker.sandbox_guard import (
    SandboxPolicy,
    SandboxSecurityError,
    sandbox_execution_context,
)


class ApprovalInterruption(Exception):
    """Raised when an MCP tool invocation requires Human-in-the-Loop (HITL) approval."""
    def __init__(self, service: str, tool: str, arguments: Dict[str, Any], reason: str = ""):
        self.service = service
        self.tool = tool
        self.arguments = arguments
        self.reason = reason or f"Tool '{service}.{tool}' requires human approval before execution."
        super().__init__(self.reason)


class MCPToolCallable:
    """Callable proxy for a single tool under an MCP service."""
    def __init__(self, bridge: "MCPBridge", service_name: str, tool_name: str):
        self._bridge = bridge
        self._service_name = service_name
        self._tool_name = tool_name

    def __call__(self, *args: Any, **kwargs: Any) -> Any:
        # Merge positional args if dictionary was passed
        merged_args: Dict[str, Any] = {}
        if args:
            if len(args) == 1 and isinstance(args[0], dict):
                merged_args.update(args[0])
            else:
                for idx, a in enumerate(args):
                    merged_args[f"arg_{idx}"] = a
        merged_args.update(kwargs)

        return self._bridge.invoke_sync(self._service_name, self._tool_name, merged_args)

    def __repr__(self) -> str:
        return f"<MCPToolCallable {self._service_name}.{self._tool_name}>"


class MCPServiceProxy:
    """Dynamic service proxy supporting mcp.<service>.<tool>(...) syntax."""
    def __init__(self, bridge: "MCPBridge", service_name: str):
        self._bridge = bridge
        self._service_name = service_name

    def __getattr__(self, tool_name: str) -> MCPToolCallable:
        return MCPToolCallable(self._bridge, self._service_name, tool_name)

    def __repr__(self) -> str:
        return f"<MCPServiceProxy service='{self._service_name}'>"


class MCPBridge:
    """Core in-sandbox bridge coordinating MCP clients, execution journal, and approvals."""

    def __init__(
        self,
        mcp_clients: Dict[str, MCPClient],
        user_id: str = "system",
        user_token: Optional[str] = None,
        user_groups: Optional[List[str]] = None,
        approval_required_tools: Optional[Set[str]] = None,
        prior_journal: Optional[List[Dict[str, Any]]] = None,
    ):
        self._clients = mcp_clients
        self._user_id = user_id
        self._user_token = user_token
        self._user_groups = user_groups or []
        self._approval_required_tools = approval_required_tools or set()
        
        # Execution journal for deterministic idempotency:
        # list of {"service": ..., "tool": ..., "args": ..., "result": ...}
        self.journal: List[Dict[str, Any]] = []
        self._memoized_cache: Dict[str, Any] = {}

        if prior_journal:
            for entry in prior_journal:
                key = self._cache_key(entry["service"], entry["tool"], entry.get("args", {}))
                self._memoized_cache[key] = entry.get("result")
                self.journal.append(entry)

    def _cache_key(self, service: str, tool: str, args: Dict[str, Any]) -> str:
        serialized = json.dumps(args, sort_keys=True, default=str)
        return f"{service}::{tool}::{serialized}"

    def __getattr__(self, service_name: str) -> MCPServiceProxy:
        return MCPServiceProxy(self, service_name)

    def register_client(self, name: str, client: MCPClient) -> None:
        self._clients[name] = client

    def search(self, query: str) -> List[Dict[str, Any]]:
        """Progressive disclosure tool discovery inside the script."""
        query_lower = query.lower()
        matches = []
        for service_name, client in self._clients.items():
            if query_lower in service_name.lower():
                matches.append({"service": service_name, "transport": client.transport, "url": client.url})
        return matches

    def invoke_sync(self, service_name: str, tool_name: str, arguments: Dict[str, Any]) -> Any:
        """Invokes the MCP tool synchronously within Python code."""
        key = self._cache_key(service_name, tool_name, arguments)

        # 1. Check memoized journal (Idempotency Replay on Approval Resume)
        if key in self._memoized_cache:
            return self._memoized_cache[key]

        # 2. Check Approval Requirements
        qualified_name = f"{service_name}.{tool_name}"
        if qualified_name in self._approval_required_tools or tool_name in self._approval_required_tools:
            raise ApprovalInterruption(service_name, tool_name, arguments)

        # 3. Locate Client
        client = self._clients.get(service_name)
        if not client:
            # Fallback check if service_name is in singular/plural or matches prefix
            found = None
            for s_name, c in self._clients.items():
                if s_name.lower().replace("-", "_") == service_name.lower().replace("-", "_"):
                    found = c
                    break
            if not found:
                raise AttributeError(f"No configured MCP service named '{service_name}'. Available: {list(self._clients.keys())}")
            client = found

        # 4. Invoke MCP tool via dedicated execution
        coro = client.invoke_tool(
            tool_name=tool_name,
            arguments=arguments,
            user_id=self._user_id,
            user_token=self._user_token,
            user_groups=self._user_groups,
        )

        def _run_async(c: Any) -> Any:
            new_loop = asyncio.new_event_loop()
            try:
                asyncio.set_event_loop(new_loop)
                return new_loop.run_until_complete(c)
            finally:
                new_loop.close()

        try:
            asyncio.get_running_loop()
            import concurrent.futures
            with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
                result = pool.submit(_run_async, coro).result(timeout=30.0)
        except RuntimeError:
            result = _run_async(coro)

        # 5. Record to Journal
        self._memoized_cache[key] = result
        self.journal.append({
            "service": service_name,
            "tool": tool_name,
            "args": arguments,
            "result": result,
            "timestamp": time.time()
        })

        return result


class ReadOnlyDict(dict):
    """Immutable dictionary view preventing unauthorized mutations to READ_ONLY memory."""
    def __setitem__(self, key: Any, value: Any) -> None:
        raise PermissionError(f"Cannot mutate key '{key}' in READ_ONLY memory. Access mode is restricted to read-only.")

    def __delitem__(self, key: Any) -> None:
        raise PermissionError(f"Cannot delete key '{key}' from READ_ONLY memory. Access mode is restricted to read-only.")

    def pop(self, *args: Any, **kwargs: Any) -> Any:
        raise PermissionError("Cannot pop items from READ_ONLY memory. Access mode is restricted to read-only.")

    def popitem(self) -> Any:
        raise PermissionError("Cannot pop items from READ_ONLY memory. Access mode is restricted to read-only.")

    def clear(self) -> None:
        raise PermissionError("Cannot clear READ_ONLY memory. Access mode is restricted to read-only.")

    def update(self, *args: Any, **kwargs: Any) -> None:
        raise PermissionError("Cannot update READ_ONLY memory. Access mode is restricted to read-only.")

    def setdefault(self, key: Any, default: Any = None) -> Any:
        raise PermissionError("Cannot setdefault in READ_ONLY memory. Access mode is restricted to read-only.")


class MemoryNamespace:
    """Pre-mounted private and group-shared memory context for Code Mode agents.
    
    Attributes:
        private: Dict representing private memory state of this agent.
        shared: Dict representing mounted shared memory blackboards.
        group: Dict mapping group_name -> {topic: state} for clean group-scoped access.
    """
    def __init__(
        self,
        private: Optional[Dict[str, Any]] = None,
        shared: Optional[Dict[str, Any]] = None,
        read_only_keys: Optional[Set[str]] = None,
    ):
        self.private: Dict[str, Any] = dict(private) if private else {}
        self.shared: Dict[str, Any] = {}
        self.group: Dict[str, Dict[str, Any]] = {}
        ro_keys = read_only_keys or set()

        if shared:
            for k, v in shared.items():
                is_ro = k in ro_keys
                val = ReadOnlyDict(v) if is_ro and isinstance(v, dict) else (dict(v) if isinstance(v, dict) else v)
                self.shared[k] = val

                # Populate group-scoped section: memory.group["sre-team"]["infra-incidents"]
                if "/" in k:
                    grp, topic = k.split("/", 1)
                    if grp not in self.group:
                        self.group[grp] = {}
                    self.group[grp][topic] = val

    def __getitem__(self, key: str) -> Any:
        """Syntactic sugar allowing memory['group/topic'] direct lookup."""
        if key in self.shared:
            return self.shared[key]
        if "/" in key:
            grp, topic = key.split("/", 1)
            if grp in self.group and topic in self.group[grp]:
                return self.group[grp][topic]
        raise KeyError(key)

    def to_dict(self) -> Dict[str, Any]:
        """Serializes mutable memory state back to dictionary for persistence."""
        serialized_shared = {}
        for k, v in self.shared.items():
            if isinstance(v, (dict, ReadOnlyDict)):
                serialized_shared[k] = dict(v)
            else:
                serialized_shared[k] = v
        return {
            "private": dict(self.private),
            "shared": serialized_shared
        }


class RunInterval:
    """Airflow-style execution time interval."""
    def __init__(self, start: Optional[str] = None, end: Optional[str] = None):
        self.start = start
        self.end = end

    def __repr__(self) -> str:
        return f"<RunInterval start='{self.start}' end='{self.end}'>"


class RunContext:
    """Runtime execution context for periodic/autonomous runs."""
    def __init__(self, interval_start: Optional[str] = None, interval_end: Optional[str] = None):
        self.interval = RunInterval(interval_start, interval_end)

    def __repr__(self) -> str:
        return f"<RunContext interval={self.interval}>"


class CodeModeRunner:
    """Executes validated Python code in an isolated scope with stdout capture & state extraction."""

    @staticmethod
    def execute(
        code: str,
        bridge: MCPBridge,
        session_state: Optional[Dict[str, Any]] = None,
        memory: Optional[MemoryNamespace] = None,
        context: Optional[RunContext] = None,
        timeout_seconds: int = 30,
        sandbox_policy: Optional[SandboxPolicy] = None,
    ) -> Dict[str, Any]:
        session_dict = session_state if session_state is not None else {}
        memory_obj = memory if memory is not None else MemoryNamespace()
        context_obj = context if context is not None else RunContext()
        active_policy = sandbox_policy or SandboxPolicy()

        # Build safe isolated globals dictionary
        safe_globals: Dict[str, Any] = {
            "__name__": "__main__",
            "__builtins__": {
                k: v for k, v in __builtins__.__dict__.items()
                if k not in {"eval", "exec", "compile", "__import__", "open", "input", "breakpoint", "getattr", "setattr", "delattr", "type"}
            } if hasattr(__builtins__, "__dict__") else __builtins__,
            "mcp": bridge,
            "session": session_dict,
            "memory": memory_obj,
            "context": context_obj,
            "json": json,
        }

        # Inject safe built-in functions
        import math, datetime, re, collections, itertools, random, decimal, string
        safe_globals.update({
            "math": math,
            "datetime": datetime,
            "re": re,
            "collections": collections,
            "itertools": itertools,
            "random": random,
            "decimal": decimal,
            "string": string,
        })

        stdout_buf = io.StringIO()
        stderr_buf = io.StringIO()
        old_stdout = sys.stdout
        old_stderr = sys.stderr

        start_time = time.perf_counter()

        try:
            sys.stdout = stdout_buf
            sys.stderr = stderr_buf

            with sandbox_execution_context(active_policy):
                # Compile into bytecode
                compiled = compile(code, "<code_mode_script>", "exec")
                exec(compiled, safe_globals)

            duration_ms = int((time.perf_counter() - start_time) * 1000)
            stdout = stdout_buf.getvalue()
            stderr = stderr_buf.getvalue()

            return {
                "success": True,
                "status": "COMPLETED",
                "stdout": stdout,
                "stderr": stderr,
                "durationMs": duration_ms,
                "journal": bridge.journal,
                "sessionState": session_dict,
                "memoryState": memory_obj.to_dict(),
                "error": None,
                "localVariables": None,
                "traceback": None,
                "pendingApproval": None
            }

        except ApprovalInterruption as ai:
            duration_ms = int((time.perf_counter() - start_time) * 1000)
            return {
                "success": False,
                "status": "WAITING_APPROVAL",
                "stdout": stdout_buf.getvalue(),
                "stderr": stderr_buf.getvalue(),
                "durationMs": duration_ms,
                "journal": bridge.journal,
                "sessionState": session_dict,
                "memoryState": memory_obj.to_dict(),
                "error": str(ai),
                "localVariables": None,
                "traceback": None,
                "pendingApproval": {
                    "service": ai.service,
                    "tool": ai.tool,
                    "arguments": ai.arguments,
                    "reason": ai.reason
                }
            }

        except Exception as e:
            duration_ms = int((time.perf_counter() - start_time) * 1000)
            tb_str = traceback.format_exc()
            
            # Extract local variables at failure frame for Self-Healing prompt
            local_vars_snapshot: Dict[str, str] = {}
            tb = sys.exc_info()[2]
            while tb and tb.tb_next:
                tb = tb.tb_next
            if tb and tb.tb_frame:
                frame_locals = tb.tb_frame.f_locals
                for k, v in frame_locals.items():
                    if not k.startswith("_") and k not in {"mcp", "session", "memory", "context", "json", "math", "datetime", "re"}:
                        try:
                            local_vars_snapshot[k] = repr(v)[:200]
                        except Exception:
                            local_vars_snapshot[k] = "<unrepresentable>"

            return {
                "success": False,
                "status": "FAILED",
                "stdout": stdout_buf.getvalue(),
                "stderr": stderr_buf.getvalue(),
                "durationMs": duration_ms,
                "journal": bridge.journal,
                "sessionState": session_dict,
                "memoryState": memory_obj.to_dict(),
                "error": f"{type(e).__name__}: {str(e)}",
                "localVariables": local_vars_snapshot,
                "traceback": tb_str,
                "pendingApproval": None
            }

        finally:
            sys.stdout = old_stdout
            sys.stderr = old_stderr
            try:
                stdout_buf.close()
                stderr_buf.close()
            except Exception:
                pass
            try:
                safe_globals.clear()
            except Exception:
                pass
            import gc
            gc.collect()
