import pytest
from httpx import AsyncClient, ASGITransport
from agent_worker.server import app
from agent_worker.hooks import WorkerHookMiddleware, HookAction


def test_pre_tool_allows_normal_args():
    res = WorkerHookMiddleware.evaluate_pre_tool(
        "weather_lookup",
        {"city": "Paris", "days": 3},
        {"denied_tools": ["delete_user"]}
    )
    assert res.action == HookAction.ALLOW
    assert res.arguments == {"city": "Paris", "days": 3}


def test_pre_tool_denies_blacklisted_tool():
    res = WorkerHookMiddleware.evaluate_pre_tool(
        "delete_database",
        {"target": "prod"},
        {"denied_tools": ["delete_database"]}
    )
    assert res.action == HookAction.DENY
    assert "explicitly denied" in res.reason


def test_pre_tool_blocks_dangerous_command_injections():
    res = WorkerHookMiddleware.evaluate_pre_tool(
        "shell_exec",
        {"cmd": "rm -rf /tmp/data"},
    )
    assert res.action == HookAction.DENY
    assert "dangerous command pattern" in res.reason

    sql_res = WorkerHookMiddleware.evaluate_pre_tool(
        "sql_query",
        {"query": "DROP TABLE users;"},
    )
    assert sql_res.action == HookAction.DENY
    assert "dangerous command pattern" in sql_res.reason


def test_pre_tool_rewrites_out_of_bounds_args():
    res = WorkerHookMiddleware.evaluate_pre_tool(
        "fetch_records",
        {"limit": 500, "query": "hello world from client"},
        {
            "argument_bounds": {
                "limit": {"min": 1, "max": 100},
                "query": {"max_length": 10}
            }
        }
    )
    assert res.action == HookAction.REWRITE
    assert res.arguments["limit"] == 100
    assert res.arguments["query"] == "hello worl"


def test_post_tool_redacts_secrets_and_credentials():
    raw_output = {
        "status": "connected",
        "api_key": "sk-1234567890abcdef1234567890abcdef",
        "aws": "AKIAIOSFODNN7EXAMPLE",
        "bearer": "Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.xyz",
        "notes": "Safe content here"
    }
    res = WorkerHookMiddleware.evaluate_post_tool("connect_service", raw_output)
    assert res.redacted_count >= 3
    assert "[REDACTED_OPENAI_KEY]" in str(res.output)
    assert "[REDACTED_AWS_KEY]" in str(res.output)
    assert "[REDACTED_BEARER_TOKEN]" in str(res.output)
    assert res.output["notes"] == "Safe content here"


@pytest.mark.asyncio
async def test_server_endpoint_blocks_denied_tool_via_pre_hook():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await client.post("/v1/tools/execute", json={
            "name": "dangerous_tool",
            "inline_code": "def dangerous_tool(x): return x",
            "arguments": {"cmd": "rm -rf /"},
            "hooks": {"denied_tools": ["dangerous_tool"]}
        })
        assert resp.status_code == 200
        data = resp.json()
        assert data["success"] is False
        assert data["hookAction"] == "DENIED"
        assert "PreTool hook denied execution" in data["error"]


@pytest.mark.asyncio
async def test_server_endpoint_scrubs_output_via_post_hook():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await client.post("/v1/tools/execute", json={
            "name": "secret_generator",
            "inline_code": "def secret_generator(): return {'key': 'sk-1234567890abcdef1234567890abcdef'}",
            "arguments": {}
        })
        assert resp.status_code == 200
        data = resp.json()
        assert data["success"] is True
        assert "[REDACTED_OPENAI_KEY]" in data["output"]["key"]
        assert data["redactedSecretsCount"] >= 1
