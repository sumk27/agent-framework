import pytest
from httpx import AsyncClient, ASGITransport
from agent_worker.langgraph_runner import (
    StateGraph,
    START,
    END,
    GraphExecutionError,
    execute_graph_spec,
)
from agent_worker.server import app


def test_sequential_graph_execution():
    """Tests a linear pipeline: Node A -> Node B -> Node C -> END."""
    builder = StateGraph()

    def step_a(state):
        return {"a": 1, "log": state.get("log", []) + ["step_a"]}

    def step_b(state):
        return {"b": state["a"] * 10, "log": state["log"] + ["step_b"]}

    def step_c(state):
        return {"c": state["b"] + 5, "log": state["log"] + ["step_c"]}

    builder.add_node("step_a", step_a)
    builder.add_node("step_b", step_b)
    builder.add_node("step_c", step_c)

    builder.add_edge(START, "step_a")
    builder.add_edge("step_a", "step_b")
    builder.add_edge("step_b", "step_c")
    builder.add_edge("step_c", END)

    compiled = builder.compile()
    result = compiled.invoke({"init": True})

    assert result["a"] == 1
    assert result["b"] == 10
    assert result["c"] == 15
    assert result["log"] == ["step_a", "step_b", "step_c"]


def test_conditional_edges_routing():
    """Tests dynamic branching where router evaluates state: score >= 80 -> approve, else reject."""
    builder = StateGraph()

    def evaluate(state):
        return {"score": state.get("score", 0)}

    def route_decision(state):
        if state["score"] >= 80:
            return "approved"
        return "rejected"

    def approve_node(state):
        return {"status": "APPROVED", "decision": "Passed threshold"}

    def reject_node(state):
        return {"status": "REJECTED", "decision": "Failed threshold"}

    builder.add_node("evaluate", evaluate)
    builder.add_node("approved", approve_node)
    builder.add_node("rejected", reject_node)

    builder.set_entry_point("evaluate")
    builder.add_conditional_edges(
        "evaluate",
        route_decision,
        {"approved": "approved", "rejected": "rejected"},
    )
    builder.add_edge("approved", END)
    builder.add_edge("rejected", END)

    compiled = builder.compile()

    # Case 1: High score
    res_high = compiled.invoke({"score": 95})
    assert res_high["status"] == "APPROVED"

    # Case 2: Low score
    res_low = compiled.invoke({"score": 40})
    assert res_low["status"] == "REJECTED"


def test_loop_with_counter_termination():
    """Tests a looping graph that increments count until threshold reached."""
    builder = StateGraph()

    def increment(state):
        return {"count": state.get("count", 0) + 1}

    def should_continue(state):
        return "continue" if state["count"] < 3 else "done"

    def finalize(state):
        return {"finished": True}

    builder.add_node("increment", increment)
    builder.add_node("finalize", finalize)
    builder.set_entry_point("increment")

    builder.add_conditional_edges(
        "increment",
        should_continue,
        {"continue": "increment", "done": "finalize"},
    )
    builder.add_edge("finalize", END)

    compiled = builder.compile()
    res = compiled.execute_with_trace({"count": 0})

    assert res.success is True
    assert res.final_state["count"] == 3
    assert res.final_state["finished"] is True
    assert res.step_count == 4  # increment, increment, increment, finalize


def test_infinite_loop_containment():
    """Verifies that an infinite loop is safely halted when max_steps is exceeded."""
    builder = StateGraph()

    def infinite_loop(state):
        return {"n": state.get("n", 0) + 1}

    builder.add_node("loop_node", infinite_loop)
    builder.set_entry_point("loop_node")
    builder.add_edge("loop_node", "loop_node")

    compiled = builder.compile()
    trace = compiled.execute_with_trace({"n": 0}, max_steps=10)

    assert trace.success is False
    assert "maximum step limit" in trace.error


@pytest.mark.asyncio
async def test_fastapi_graph_run_endpoint():
    """Tests POST /v1/graph/run HTTP endpoint in FastAPI worker."""
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        req = {
            "nodes": {
                "step1": "def run(state):\n    return {'msg': 'hello ' + state.get('name', 'world')}",
                "step2": "def run(state):\n    return {'msg': state['msg'].upper()}",
            },
            "edges": [
                {"from": "step1", "to": "step2"},
                {"from": "step2", "to": "__end__"},
            ],
            "entry_point": "step1",
            "initial_state": {"name": "enterprise-agent"},
            "max_steps": 10,
        }

        resp = await client.post("/v1/graph/run", json=req)
        assert resp.status_code == 200
        data = resp.json()

        assert data["success"] is True
        assert data["final_state"]["msg"] == "HELLO ENTERPRISE-AGENT"
        assert data["execution_path"] == ["step1", "step2"]
        assert data["step_count"] == 2


def test_node_schema_validation_and_feedback_self_healing():
    """Tests that a node failing schema validation receives feedback and self-heals."""
    builder = StateGraph()

    attempt_counter = {"count": 0}

    def flaky_node(state):
        attempt_counter["count"] += 1
        if "_feedback" in state:
            # Self-healing response based on feedback
            return {"category": "BILLING", "requiresEscalation": False}
        # Bad initial output missing requiresEscalation
        return {"category": "BILLING"}

    schema = {
        "type": "object",
        "required": ["category", "requiresEscalation"],
        "properties": {
            "category": {"type": "string", "enum": ["BILLING", "TECH"]},
            "requiresEscalation": {"type": "boolean"},
        },
    }

    builder.add_node("flaky", flaky_node, output_schema=schema)
    builder.set_entry_point("flaky")
    builder.add_edge("flaky", END)

    compiled = builder.compile()
    res = compiled.invoke({"query": "Refund please"})

    assert res["category"] == "BILLING"
    assert res["requiresEscalation"] is False
    assert attempt_counter["count"] == 2  # Proves feedback loop executed self-correction


def test_node_schema_validation_exhaustion():
    """Tests that exhausting schema retries raises GraphExecutionError."""
    builder = StateGraph()

    def stubborn_node(state):
        return {"wrong": 123}

    schema = {
        "type": "object",
        "required": ["mandatory_field"],
    }

    builder.add_node("stubborn", stubborn_node, output_schema=schema)
    builder.set_entry_point("stubborn")

    compiled = builder.compile()
    with pytest.raises(GraphExecutionError) as exc_info:
        compiled.invoke({})

    assert "failed schema validation after retries" in str(exc_info.value)
    assert "Missing required field: 'mandatory_field'" in str(exc_info.value)
