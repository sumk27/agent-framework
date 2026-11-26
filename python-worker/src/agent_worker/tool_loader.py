"""Dynamic Python Tool Loader and JSON Schema Introspector.

Allows users to write pure Python functions (in separate files or inline code)
and automatically exposes them as typed LLM tools without requiring boilerplate.
"""

import inspect
import importlib.util
import os
import sys
import ast
from typing import Any, Callable, Dict, Optional, Set, Tuple, get_type_hints
from agent_worker.sandbox_guard import SandboxPolicy, sandbox_execution_context

BANNED_INLINE_MODULES: Set[str] = {
    "subprocess", "shutil", "ctypes", "pty", "commands",
    "pickle", "marshal", "importlib", "builtins", "__builtin__",
}


def python_type_to_json_schema(py_type: Any) -> Dict[str, Any]:
    """Maps a Python type to standard JSON Schema."""
    if py_type is str:
        return {"type": "string"}
    elif py_type is int:
        return {"type": "integer"}
    elif py_type is float:
        return {"type": "number"}
    elif py_type is bool:
        return {"type": "boolean"}
    elif py_type is list or getattr(py_type, "__origin__", None) is list:
        return {"type": "array"}
    elif py_type is dict or getattr(py_type, "__origin__", None) is dict:
        return {"type": "object"}
    else:
        return {"type": "string"}


class ToolMetadata:
    def __init__(
        self,
        name: str,
        description: str,
        parameters_schema: Dict[str, Any],
        callable_fn: Callable[..., Any]
    ):
        self.name = name
        self.description = description
        self.parameters_schema = parameters_schema
        self.callable_fn = callable_fn

    def to_dict(self) -> Dict[str, Any]:
        return {
            "name": self.name,
            "description": self.description,
            "parameters": self.parameters_schema,
        }


class ToolLoader:
    """Loads Python functions and auto-extracts parameters schema from docstrings and type hints."""

    @staticmethod
    def introspect_function(name: str, fn: Callable[..., Any], description: Optional[str] = None) -> ToolMetadata:
        sig = inspect.signature(fn)
        doc = inspect.getdoc(fn) or description or f"Tool {name}"
        type_hints = get_type_hints(fn)

        properties: Dict[str, Any] = {}
        required: list[str] = []

        for param_name, param in sig.parameters.items():
            if param_name in ("self", "cls"):
                continue

            param_type = type_hints.get(param_name, str)
            schema = python_type_to_json_schema(param_type)
            schema["description"] = f"Parameter {param_name}"
            properties[param_name] = schema

            if param.default is inspect.Parameter.empty:
                required.append(param_name)

        parameters_schema = {
            "type": "object",
            "properties": properties,
            "required": required,
        }

        return ToolMetadata(
            name=name,
            description=doc,
            parameters_schema=parameters_schema,
            callable_fn=fn,
        )

    @classmethod
    def load_from_entrypoint(cls, name: str, entrypoint: str, base_dir: str = ".") -> ToolMetadata:
        """Loads a tool from 'path/to/file.py:function_name'."""
        if ":" not in entrypoint:
            raise ValueError(f"Invalid entrypoint format: '{entrypoint}'. Expected 'path/file.py:function_name'")

        rel_path, func_name = entrypoint.split(":", 1)
        full_path = os.path.abspath(os.path.join(base_dir, rel_path))

        if not os.path.isfile(full_path):
            raise FileNotFoundError(f"Tool script file not found at: {full_path}")

        module_name = f"dynamic_tool_{name}_{os.path.basename(rel_path).replace('.', '_')}"
        spec = importlib.util.spec_from_file_location(module_name, full_path)
        if spec is None or spec.loader is None:
            raise ImportError(f"Cannot load module spec from {full_path}")

        module = importlib.util.module_from_spec(spec)
        sys.modules[module_name] = module
        spec.loader.exec_module(module)

        if not hasattr(module, func_name):
            raise AttributeError(f"Module {rel_path} does not export function '{func_name}'")

        fn = getattr(module, func_name)
        return cls.introspect_function(name, fn)

    @classmethod
    def load_from_inline_code(
        cls,
        name: str,
        inline_code: str,
        description: Optional[str] = None,
        policy: Optional[SandboxPolicy] = None
    ) -> ToolMetadata:
        """Loads a tool from inline Python source code with AST security validation and sandbox containment."""
        try:
            tree = ast.parse(inline_code)
        except SyntaxError as e:
            raise ValueError(f"Syntax error in inline tool '{name}': {e.msg} at line {e.lineno}")

        # Block dangerous primitives, prohibited modules, and internal attribute introspection during loading
        for node in ast.walk(tree):
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Name):
                if node.func.id in ("eval", "exec", "compile", "open", "breakpoint"):
                    raise ValueError(f"Security violation: inline tool '{name}' invokes restricted primitive '{node.func.id}()'")
            if isinstance(node, ast.Attribute) and node.attr in ("__subclasses__", "__globals__", "__builtins__", "__loader__", "__spec__"):
                raise ValueError(f"Security violation: inline tool '{name}' accesses restricted attribute '{node.attr}'")
            if isinstance(node, ast.Import):
                for alias in node.names:
                    root_mod = alias.name.split(".")[0]
                    if root_mod in BANNED_INLINE_MODULES or alias.name in BANNED_INLINE_MODULES:
                        raise ValueError(f"Security violation: inline tool '{name}' imports prohibited module '{alias.name}'")
                    if root_mod == "urllib" and alias.name != "urllib.parse" and not alias.name.startswith("urllib.parse."):
                        raise ValueError(f"Security violation: inline tool '{name}' imports restricted module '{alias.name}'. Only 'urllib.parse' is permitted from urllib.")
            if isinstance(node, ast.ImportFrom):
                full_mod = node.module or ""
                root_mod = full_mod.split(".")[0]
                if root_mod in BANNED_INLINE_MODULES or full_mod in BANNED_INLINE_MODULES:
                    raise ValueError(f"Security violation: inline tool '{name}' imports from prohibited module '{full_mod}'")
                if root_mod == "urllib":
                    if full_mod == "urllib":
                        for alias in node.names:
                            if alias.name != "parse":
                                raise ValueError(f"Security violation: inline tool '{name}' imports restricted attribute '{alias.name}' from 'urllib'")
                    elif full_mod != "urllib.parse" and not full_mod.startswith("urllib.parse."):
                        raise ValueError(f"Security violation: inline tool '{name}' imports from restricted module '{full_mod}'. Only 'urllib.parse' is permitted from urllib.")

        local_scope: Dict[str, Any] = {}
        with sandbox_execution_context(policy or SandboxPolicy()):
            exec(compile(inline_code, f"<inline_tool_{name}>", "exec"), local_scope)

        # Look for 'run' or a function matching the tool name, or the first callable
        candidate_fn: Optional[Callable[..., Any]] = None
        if "run" in local_scope and callable(local_scope["run"]):
            candidate_fn = local_scope["run"]
        elif name in local_scope and callable(local_scope[name]):
            candidate_fn = local_scope[name]
        else:
            for k, v in local_scope.items():
                if callable(v) and not k.startswith("__"):
                    candidate_fn = v
                    break

        if candidate_fn is None:
            raise ValueError(f"No executable function found in inline code for tool '{name}'")

        return cls.introspect_function(name, candidate_fn, description)
