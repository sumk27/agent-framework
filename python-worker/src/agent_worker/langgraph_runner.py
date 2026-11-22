"""LangGraph-compatible State Graph Engine for Multi-Agent Workflows.

Provides graph-based state machine execution supporting:
- Declarative nodes and state transitions
- Direct and conditional branching edges
- Dynamic state merging and delta application
- Cycle containment and max iteration guards
- Full execution trace recording (node path, step duration, state history)
"""

import inspect
import time
from typing import Any, Callable, Dict, List, Optional, Union
from pydantic import BaseModel, Field

START = "__start__"
END = "__end__"


class GraphExecutionError(Exception):
    """Raised when graph execution encounters a runtime or cycle error."""
    pass


def validate_dict_schema(data: Any, schema: Dict[str, Any]) -> List[str]:
    """Validates dictionary output against JSON Schema specification."""
    errors: List[str] = []
    if not isinstance(data, dict):
        return ["Output must be a dictionary"]

    for req in schema.get("required", []):
        if req not in data or data[req] is None:
            errors.append(f"Missing required field: '{req}'")

    for prop, prop_def in schema.get("properties", {}).items():
        if prop in data and data[prop] is not None:
            val = data[prop]
            exp_type = prop_def.get("type")
            if exp_type == "string" and not isinstance(val, str):
                errors.append(f"Field '{prop}' must be string, got {type(val).__name__}")
            elif exp_type == "boolean" and not isinstance(val, bool):
                errors.append(f"Field '{prop}' must be boolean, got {type(val).__name__}")
            elif exp_type in ("number", "integer") and not isinstance(val, (int, float)):
                errors.append(f"Field '{prop}' must be number, got {type(val).__name__}")
            elif exp_type == "array" and not isinstance(val, list):
                errors.append(f"Field '{prop}' must be array, got {type(val).__name__}")
            elif exp_type == "object" and not isinstance(val, dict):
                errors.append(f"Field '{prop}' must be object, got {type(val).__name__}")
            if "enum" in prop_def and val not in prop_def["enum"]:
                errors.append(f"Field '{prop}' value '{val}' not in allowed enum: {prop_def['enum']}")
    return errors


class GraphRunResult(BaseModel):
    success: bool
    final_state: Dict[str, Any]
    execution_path: List[str]
    step_count: int
    duration_ms: float
    history: List[Dict[str, Any]] = Field(default_factory=list)
    error: Optional[str] = None


class CompiledGraph:
    """Compiled state graph ready for deterministic or async execution."""

    def __init__(
        self,
        nodes: Dict[str, Callable[[Dict[str, Any]], Union[Dict[str, Any], Any]]],
        edges: Dict[str, str],
        conditional_edges: Dict[str, tuple[Callable[[Dict[str, Any]], str], Optional[Dict[str, str]]]],
        entry_point: str,
        node_schemas: Optional[Dict[str, Dict[str, Any]]] = None,
    ):
        self.nodes = nodes
        self.edges = edges
        self.conditional_edges = conditional_edges
        self.entry_point = entry_point
        self.node_schemas = node_schemas or {}

    def invoke(
        self,
        initial_state: Dict[str, Any],
        config: Optional[Dict[str, Any]] = None,
    ) -> Dict[str, Any]:
        """Synchronously executes the graph state machine from entry_point until END."""
        res = self._execute(initial_state, config or {})
        if not res.success:
            raise GraphExecutionError(res.error or "Graph execution failed")
        return res.final_state

    async def ainvoke(
        self,
        initial_state: Dict[str, Any],
        config: Optional[Dict[str, Any]] = None,
    ) -> Dict[str, Any]:
        """Asynchronously executes the graph state machine."""
        return self.invoke(initial_state, config)

    def execute_with_trace(
        self,
        initial_state: Dict[str, Any],
        max_steps: int = 25,
    ) -> GraphRunResult:
        """Executes the graph and returns comprehensive execution telemetry."""
        return self._execute(initial_state, {"max_steps": max_steps})

    def _execute(
        self,
        initial_state: Dict[str, Any],
        config: Dict[str, Any],
    ) -> GraphRunResult:
        start_time = time.perf_counter()
        current_state = dict(initial_state)
        current_node = self.entry_point
        execution_path: List[str] = []
        history: List[Dict[str, Any]] = []
        max_steps = config.get("max_steps", 25)
        step_count = 0

        try:
            while current_node != END:
                if step_count >= max_steps:
                    raise GraphExecutionError(
                        f"Execution exceeded maximum step limit ({max_steps}) - potential infinite loop detected."
                    )

                if current_node not in self.nodes:
                    raise GraphExecutionError(f"Node '{current_node}' not found in registered graph nodes.")

                step_count += 1
                execution_path.append(current_node)
                node_fn = self.nodes[current_node]

                # Execute node
                step_start = time.perf_counter()
                if inspect.iscoroutinefunction(node_fn):
                    import asyncio
                    delta = asyncio.run(node_fn(current_state))
                else:
                    delta = node_fn(current_state)

                # Schema validation & feedback self-healing loop
                schema = self.node_schemas.get(current_node)
                if schema and isinstance(delta, dict):
                    val_errors = validate_dict_schema(delta, schema)
                    if val_errors:
                        for _ in range(2):
                            retry_state = dict(current_state)
                            retry_state["_feedback"] = (
                                f"Output failed schema validation: {'; '.join(val_errors)}. "
                                f"Please produce valid dictionary adhering to schema."
                            )
                            if inspect.iscoroutinefunction(node_fn):
                                import asyncio
                                delta = asyncio.run(node_fn(retry_state))
                            else:
                                delta = node_fn(retry_state)
                            if isinstance(delta, dict):
                                val_errors = validate_dict_schema(delta, schema)
                                if not val_errors:
                                    break
                        if val_errors:
                            raise GraphExecutionError(
                                f"Node '{current_node}' failed schema validation after retries: {'; '.join(val_errors)}"
                            )

                if isinstance(delta, dict):
                    current_state.update(delta)

                step_dur = (time.perf_counter() - step_start) * 1000
                history.append({
                    "step": step_count,
                    "node": current_node,
                    "duration_ms": round(step_dur, 2),
                    "state_snapshot": dict(current_state),
                })

                # Resolve next transition
                if current_node in self.conditional_edges:
                    router_fn, path_map = self.conditional_edges[current_node]
                    target = router_fn(current_state)
                    if path_map and target in path_map:
                        current_node = path_map[target]
                    else:
                        current_node = target
                elif current_node in self.edges:
                    current_node = self.edges[current_node]
                else:
                    # Default to END if no outbound edge configured
                    current_node = END

            total_dur = (time.perf_counter() - start_time) * 1000
            return GraphRunResult(
                success=True,
                final_state=current_state,
                execution_path=execution_path,
                step_count=step_count,
                duration_ms=round(total_dur, 2),
                history=history,
            )
        except Exception as e:
            total_dur = (time.perf_counter() - start_time) * 1000
            return GraphRunResult(
                success=False,
                final_state=current_state,
                execution_path=execution_path,
                step_count=step_count,
                duration_ms=round(total_dur, 2),
                history=history,
                error=str(e),
            )


class StateGraph:
    """Builder for constructing multi-node state graphs."""

    def __init__(self, state_schema: Any = None):
        self.state_schema = state_schema
        self.nodes: Dict[str, Callable[[Dict[str, Any]], Union[Dict[str, Any], Any]]] = {}
        self.node_schemas: Dict[str, Dict[str, Any]] = {}
        self.edges: Dict[str, str] = {}
        self.conditional_edges: Dict[str, tuple[Callable[[Dict[str, Any]], str], Optional[Dict[str, str]]]] = {}
        self.entry_point: Optional[str] = None

    def add_node(
        self,
        name: str,
        action: Union[Callable[[Dict[str, Any]], Union[Dict[str, Any], Any]], str],
        output_schema: Optional[Dict[str, Any]] = None,
    ) -> "StateGraph":
        """Adds a named node to the graph with a Python callable or executable code string."""
        if callable(action):
            self.nodes[name] = action
        elif isinstance(action, str):
            # Dynamic function compilation
            scope: Dict[str, Any] = {}
            exec(action, scope)
            fn = next((v for k, v in scope.items() if callable(v) and not k.startswith("__")), None)
            if not fn:
                raise ValueError(f"No callable function found in code string for node '{name}'")
            self.nodes[name] = fn
        else:
            raise TypeError(f"Action for node '{name}' must be a callable or Python code string")

        if output_schema:
            self.node_schemas[name] = output_schema
        return self

    def add_edge(self, source: str, target: str) -> "StateGraph":
        """Adds a direct edge between two nodes."""
        if source == START:
            self.entry_point = target
        else:
            self.edges[source] = target
        return self

    def add_conditional_edges(
        self,
        source: str,
        path: Union[Callable[[Dict[str, Any]], str], str],
        path_map: Optional[Dict[str, str]] = None,
    ) -> "StateGraph":
        """Adds a conditional routing edge governed by a predicate/decision function."""
        if callable(path):
            router_fn = path
        elif isinstance(path, str):
            scope: Dict[str, Any] = {}
            exec(path, scope)
            fn = next((v for k, v in scope.items() if callable(v) and not k.startswith("__")), None)
            if not fn:
                raise ValueError(f"No callable function found in router code for node '{source}'")
            router_fn = fn
        else:
            raise TypeError(f"Conditional path for node '{source}' must be callable or code string")

        self.conditional_edges[source] = (router_fn, path_map)
        return self

    def set_entry_point(self, key: str) -> "StateGraph":
        """Sets the initial entry node of the state machine."""
        self.entry_point = key
        return self

    def compile(self) -> CompiledGraph:
        """Validates graph invariants and produces a CompiledGraph."""
        if not self.entry_point:
            raise GraphExecutionError("Graph has no entry point defined. Use set_entry_point() or add_edge(START, node).")
        if self.entry_point not in self.nodes:
            raise GraphExecutionError(f"Entry point node '{self.entry_point}' is not registered.")
        return CompiledGraph(
            nodes=self.nodes,
            edges=self.edges,
            conditional_edges=self.conditional_edges,
            entry_point=self.entry_point,
            node_schemas=self.node_schemas,
        )


def execute_graph_spec(spec: Dict[str, Any], initial_state: Dict[str, Any], max_steps: int = 25) -> GraphRunResult:
    """Compiles and executes a declarative JSON graph specification."""
    builder = StateGraph()

    # Register nodes and their schemas
    nodes = spec.get("nodes", {})
    node_schemas = spec.get("node_schemas", {})
    for name, code_or_fn in nodes.items():
        schema = node_schemas.get(name)
        builder.add_node(name, code_or_fn, output_schema=schema)

    # Register direct edges
    for edge in spec.get("edges", []):
        builder.add_edge(edge["from"], edge["to"])

    # Register conditional edges
    for cond in spec.get("conditional_edges", []):
        builder.add_conditional_edges(
            cond["from"],
            cond["router"],
            cond.get("path_map"),
        )

    # Set entry point
    if "entry_point" in spec:
        builder.set_entry_point(spec["entry_point"])

    compiled = builder.compile()
    return compiled.execute_with_trace(initial_state, max_steps=max_steps)
