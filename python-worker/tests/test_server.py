"""Unit and integration tests for FastAPI Worker Node HTTP Server."""

import pytest
from httpx import AsyncClient, ASGITransport
from agent_worker.server import app


@pytest.mark.asyncio
async def test_worker_health_endpoint():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        response = await client.get("/health")
        assert response.status_code == 200
        data = response.json()
        assert data["status"] == "UP"
        assert data["worker"] == "agent-worker"


@pytest.mark.asyncio
async def test_worker_execute_inline_tool():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        payload = {
            "name": "double_num",
            "inline_code": "def run(x: int) -> int:\n    return x * 2",
            "arguments": {"x": 21},
            "timeout_seconds": 5
        }
        response = await client.post("/v1/tools/execute", json=payload)
        assert response.status_code == 200
        data = response.json()
        assert data["success"] is True
        assert data["output"] == 42
        assert data["error"] is None


@pytest.mark.asyncio
async def test_worker_mcp_health_stdio():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        payload = {
            "name": "local-cli",
            "transport": "stdio",
            "command": "python -m tool"
        }
        response = await client.post("/v1/mcp/health", json=payload)
        assert response.status_code == 200
        data = response.json()
        assert data["healthy"] is True
        assert data["statusCode"] == 200


@pytest.mark.asyncio
async def test_worker_execute_large_output_truncated():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        # Generate 200 lines of output (>4096 chars)
        code = "def run() -> str:\n    return '\\n'.join([f'Line {i}: ' + 'x' * 40 for i in range(200)])"
        payload = {
            "name": "generate_logs",
            "inline_code": code,
            "arguments": {},
            "timeout_seconds": 5
        }
        response = await client.post("/v1/tools/execute", json=payload)
        assert response.status_code == 200
        data = response.json()
        assert data["success"] is True
        assert data["truncated"] is True
        assert data["totalLines"] == 200
        assert "TOOL OUTPUT TRUNCATED" in data["output"]
        assert "Line 0:" in data["output"]
        assert "Line 199:" in data["output"]


@pytest.mark.asyncio
async def test_worker_code_mode_validate():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        # Valid code
        res1 = await client.post("/v1/code-mode/validate", json={"code": "x = 10\nprint(x)"})
        assert res1.status_code == 200
        assert res1.json()["valid"] is True

        # Syntax error
        res2 = await client.post("/v1/code-mode/validate", json={"code": "def fn(\nprint('bad')"})
        assert res2.status_code == 200
        assert res2.json()["valid"] is False
        assert res2.json()["stage"] == "SYNTAX_ERROR"


@pytest.mark.asyncio
async def test_worker_code_mode_execute():
    transport = ASGITransport(app=app)
    async with AsyncClient(transport=transport, base_url="http://test") as client:
        payload = {
            "code": "data = [1, 2, 3]\nprint(f'Sum: {sum(data)}')",
            "mcp_servers": {},
            "user_id": "test_user"
        }
        res = await client.post("/v1/code-mode/execute", json=payload)
        assert res.status_code == 200
        data = res.json()
        assert data["success"] is True
        assert data["status"] == "COMPLETED"
        assert "Sum: 6" in data["stdout"]


