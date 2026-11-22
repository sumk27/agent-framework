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


class TestSuiteResult:
    def __init__(
        self,
        passed: bool,
        total_tests: int = 0,
        passed_tests: int = 0,
        failed_tests: int = 0,
        stdout: str = "",
        stderr: str = "",
        traceback: str = "",
        duration_ms: int = 0,
    ):
        self.passed = passed
        self.total_tests = total_tests
        self.passed_tests = passed_tests
        self.failed_tests = failed_tests
        self.stdout = stdout
        self.stderr = stderr
        self.traceback = traceback
        self.duration_ms = duration_ms

    def to_dict(self) -> Dict[str, Any]:
        return {
            "passed": self.passed,
            "totalTests": self.total_tests,
            "passedTests": self.passed_tests,
            "failedTests": self.failed_tests,
            "stdout": self.stdout,
            "stderr": self.stderr,
            "traceback": self.traceback,
            "durationMs": self.duration_ms,
        }


class ToolSandbox:
    """Safely executes tool functions and strict test suites with timeouts and error containment."""

    @staticmethod
    async def run_tests(
        tool_code: str,
        test_code: str,
        timeout_seconds: int = 15,
    ) -> TestSuiteResult:
        import tempfile
        import os
        import sys
        import re
        import time

        start_time = time.perf_counter()
        with tempfile.TemporaryDirectory() as tmpdir:
            tool_path = os.path.join(tmpdir, "tool_module.py")
            with open(tool_path, "w", encoding="utf-8") as f:
                f.write(tool_code)

            header = "import sys\nimport os\nsys.path.insert(0, os.path.dirname(__file__))\nfrom tool_module import *\n"
            full_test_code = header + test_code
            test_path = os.path.join(tmpdir, "test_suite.py")
            with open(test_path, "w", encoding="utf-8") as f:
                f.write(full_test_code)

            try:
                proc = await asyncio.create_subprocess_exec(
                    sys.executable,
                    "-m",
                    "pytest",
                    test_path,
                    "-v",
                    "--tb=short",
                    stdout=asyncio.subprocess.PIPE,
                    stderr=asyncio.subprocess.PIPE,
                    cwd=tmpdir,
                )
                stdout_bytes, stderr_bytes = await asyncio.wait_for(
                    proc.communicate(), timeout=timeout_seconds
                )
                stdout = stdout_bytes.decode("utf-8", errors="replace")
                stderr = stderr_bytes.decode("utf-8", errors="replace")
                exit_code = proc.returncode

                passed_match = re.search(r"(\d+)\s+passed", stdout)
                failed_match = re.search(r"(\d+)\s+failed", stdout)
                error_match = re.search(r"(\d+)\s+error", stdout)

                passed_count = int(passed_match.group(1)) if passed_match else 0
                failed_count = int(failed_match.group(1)) if failed_match else 0
                error_count = int(error_match.group(1)) if error_match else 0

                total_tests = passed_count + failed_count + error_count
                passed = (exit_code == 0) and (failed_count == 0) and (error_count == 0)

                traceback = ""
                if not passed:
                    fail_parts = re.split(r"=+\s+FAILURES\s+=+", stdout)
                    if len(fail_parts) > 1:
                        traceback = fail_parts[1].split("=== short test summary info ===")[0].strip()
                    if not traceback:
                        traceback = stdout if stdout else stderr

                duration = int((time.perf_counter() - start_time) * 1000)
                return TestSuiteResult(
                    passed=passed,
                    total_tests=total_tests,
                    passed_tests=passed_count,
                    failed_tests=failed_count + error_count,
                    stdout=stdout,
                    stderr=stderr,
                    traceback=traceback,
                    duration_ms=duration,
                )
            except asyncio.TimeoutError:
                duration = int((time.perf_counter() - start_time) * 1000)
                return TestSuiteResult(
                    passed=False,
                    total_tests=0,
                    passed_tests=0,
                    failed_tests=1,
                    stdout="",
                    stderr=f"Test suite execution timed out after {timeout_seconds} seconds",
                    traceback=f"TimeoutError: Execution exceeded {timeout_seconds}s limit",
                    duration_ms=duration,
                )
            except Exception as e:
                duration = int((time.perf_counter() - start_time) * 1000)
                return TestSuiteResult(
                    passed=False,
                    total_tests=0,
                    passed_tests=0,
                    failed_tests=1,
                    stdout="",
                    stderr=str(e),
                    traceback=f"{type(e).__name__}: {str(e)}",
                    duration_ms=duration,
                )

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
