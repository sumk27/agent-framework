"""Execution Sandbox for Local Python Tools.

Enforces execution timeouts, input argument mapping, and error isolation.
"""

import asyncio
import inspect
from typing import Any, Dict
from agent_worker.tool_loader import ToolMetadata


class ToolExecutionResult:
    def __init__(self, success: bool, output: Any = None, error: str = None, duration_ms: int = 0):
        self.success = success
        self.output = output
        self.error = error
        self.duration_ms = duration_ms

    def to_dict(self) -> Dict[str, Any]:
        return {
            "success": self.success,
            "output": self.output,
            "error": self.error,
            "durationMs": self.duration_ms,
        }


class ToolSandbox:
    """Safely executes tool functions with timeouts and error containment."""

    @staticmethod
    async def execute(tool: ToolMetadata, arguments: Dict[str, Any], timeout_seconds: int = 30) -> ToolExecutionResult:
        import time
        start_time = time.perf_counter()

        try:
            fn = tool.callable_fn
            is_async = inspect.iscoroutinefunction(fn)

            if is_async:
                output = await asyncio.wait_for(fn(**arguments), timeout=timeout_seconds)
            else:
                # Run synchronous function in default thread pool to avoid blocking the event loop
                loop = asyncio.get_running_loop()
                output = await asyncio.wait_for(
                    loop.run_in_executor(None, lambda: fn(**arguments)),
                    timeout=timeout_seconds
                )

            duration = int((time.perf_counter() - start_time) * 1000)
            return ToolExecutionResult(success=True, output=output, duration_ms=duration)

        except asyncio.TimeoutError:
            duration = int((time.perf_counter() - start_time) * 1000)
            return ToolExecutionResult(
                success=False,
                error=f"Tool execution timed out after {timeout_seconds} seconds",
                duration_ms=duration
            )
        except Exception as e:
            duration = int((time.perf_counter() - start_time) * 1000)
            return ToolExecutionResult(
                success=False,
                error=f"{type(e).__name__}: {str(e)}",
                duration_ms=duration
            )
