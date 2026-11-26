"""Pre-Flight Code-Mode Syntax & Security Validator.

Validates code syntax, disallows dangerous Python primitives (eval, exec, __subclasses__),
enforces safe import allowlists, and extracts MCP call signatures prior to execution.
"""

import ast
from typing import Any, Dict, List, Optional, Set, Tuple


class CodeModeValidator:
    ALLOWED_MODULES: Set[str] = {
        "mcp", "json", "math", "datetime", "re", "collections", "itertools",
        "typing", "functools", "random", "decimal", "string", "dataclasses",
        "time", "urllib.parse", "pandas", "numpy"
    }

    RESTRICTED_BUILTINS: Set[str] = {
        "eval", "exec", "compile", "__import__", "globals", "locals",
        "open", "input", "breakpoint", "memoryview", "bytearray", "vars", "dir"
    }

    RESTRICTED_ATTRIBUTES: Set[str] = {
        "__class__", "__subclasses__", "__bases__", "__mro__", "__code__",
        "__globals__", "__builtins__", "__loader__", "__spec__",
        "__closure__", "__dict__", "__self__", "__func__"
    }

    @classmethod
    def validate_code(cls, code: str) -> Dict[str, Any]:
        """Validates code syntax and AST security rules in < 2ms without execution."""
        if not code or not code.strip():
            return {
                "valid": False,
                "stage": "EMPTY_CODE",
                "error": "Provided code is empty.",
                "line": None,
                "offset": None,
                "mcp_calls": []
            }

        # 1. Syntax & Compilation Check
        try:
            tree = ast.parse(code)
        except SyntaxError as e:
            return {
                "valid": False,
                "stage": "SYNTAX_ERROR",
                "error": f"SyntaxError on line {e.lineno}: {e.msg}\n--> {e.text.strip() if e.text else ''}",
                "line": e.lineno,
                "offset": e.offset,
                "mcp_calls": []
            }

        # 2. AST Security & Prohibited Primitives Check
        mcp_calls: List[Dict[str, str]] = []

        for node in ast.walk(tree):
            # Check forbidden imports
            if isinstance(node, ast.Import):
                for alias in node.names:
                    root_mod = alias.name.split(".")[0]
                    if root_mod not in cls.ALLOWED_MODULES:
                        return {
                            "valid": False,
                            "stage": "SECURITY_VIOLATION",
                            "error": f"Importing '{root_mod}' is restricted in Code Mode. Allowed modules: {sorted(cls.ALLOWED_MODULES)}",
                            "line": node.lineno,
                            "offset": node.col_offset,
                            "mcp_calls": []
                        }
            elif isinstance(node, ast.ImportFrom):
                root_mod = (node.module or "").split(".")[0]
                if root_mod not in cls.ALLOWED_MODULES:
                    return {
                        "valid": False,
                        "stage": "SECURITY_VIOLATION",
                        "error": f"Importing from '{root_mod}' is restricted in Code Mode. Allowed modules: {sorted(cls.ALLOWED_MODULES)}",
                        "line": node.lineno,
                        "offset": node.col_offset,
                        "mcp_calls": []
                    }

            # Check forbidden built-in calls (eval, exec, __import__)
            if isinstance(node, ast.Call):
                if isinstance(node.func, ast.Name) and node.func.id in cls.RESTRICTED_BUILTINS:
                    return {
                        "valid": False,
                        "stage": "SECURITY_VIOLATION",
                        "error": f"Invoking restricted built-in '{node.func.id}()' is prohibited for sandbox safety.",
                        "line": node.lineno,
                        "offset": node.col_offset,
                        "mcp_calls": []
                    }

            # Check forbidden dunder attribute introspection (__subclasses__, __globals__, etc.)
            if isinstance(node, ast.Attribute) and node.attr in cls.RESTRICTED_ATTRIBUTES:
                return {
                    "valid": False,
                    "stage": "SECURITY_VIOLATION",
                    "error": f"Accessing internal attribute '{node.attr}' is prohibited.",
                    "line": node.lineno,
                    "offset": node.col_offset,
                    "mcp_calls": []
                }

            # Check reflection via getattr(obj, "restricted_attr") or obfuscated string reconstruction
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id == "getattr":
                if len(node.args) >= 2:
                    attr_arg = node.args[1]
                    if isinstance(attr_arg, ast.Constant) and isinstance(attr_arg.value, str):
                        if attr_arg.value in cls.RESTRICTED_ATTRIBUTES or any(d in attr_arg.value for d in ("__subclasses__", "__globals__", "__builtins__")):
                            return {
                                "valid": False,
                                "stage": "SECURITY_VIOLATION",
                                "error": f"Reflection on restricted attribute '{attr_arg.value}' via getattr() is prohibited.",
                                "line": node.lineno,
                                "offset": node.col_offset,
                                "mcp_calls": []
                            }
                    elif isinstance(attr_arg, ast.BinOp):
                        for subnode in ast.walk(attr_arg):
                            if isinstance(subnode, ast.Constant) and isinstance(subnode.value, str):
                                if any(s in subnode.value for s in ("subclasses", "globals", "builtins", "__class__")):
                                    return {
                                        "valid": False,
                                        "stage": "SECURITY_VIOLATION",
                                        "error": "Dynamic reflection attempting to reconstruct restricted attributes is prohibited.",
                                        "line": node.lineno,
                                        "offset": node.col_offset,
                                        "mcp_calls": []
                                    }

            # Track MCP calls for pre-flight inspection (e.g. mcp.<service>.<tool>)
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute):
                # pattern: mcp.service.tool(...)
                inner = node.func.value
                if isinstance(inner, ast.Attribute) and isinstance(inner.value, ast.Name) and inner.value.id == "mcp":
                    mcp_calls.append({
                        "service": inner.attr,
                        "tool": node.func.attr,
                        "line": node.lineno
                    })

        return {
            "valid": True,
            "stage": "ALLOWED",
            "error": None,
            "line": None,
            "offset": None,
            "mcp_calls": mcp_calls
        }
