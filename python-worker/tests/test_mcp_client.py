"""Unit tests for MCP Client with Delegated Authentication."""

import pytest
from unittest.mock import AsyncMock, patch
import httpx
from agent_worker.mcp_client import MCPClient, AuthChallengeException


@pytest.mark.asyncio
async def test_mcp_client_injects_delegated_tokens():
    client = MCPClient("jira-mcp", transport="http", url="https://mcp.internal/rpc")

    mock_response = httpx.Response(
        200,
        json={"result": {"ticketId": "PROJ-123", "status": "OPEN"}},
        request=httpx.Request("POST", "https://mcp.internal/rpc")
    )

    with patch("httpx.AsyncClient.post", new_callable=AsyncMock) as mock_post:
        mock_post.return_value = mock_response

        res = await client.invoke_tool(
            tool_name="get_ticket",
            arguments={"ticketId": "PROJ-123"},
            user_id="alice@example.com",
            user_token="alice_delegated_jwt",
            user_groups=["engineers", "support"]
        )

        assert res["ticketId"] == "PROJ-123"

        # Verify delegated identity injection in HTTP request headers
        call_kwargs = mock_post.call_args.kwargs
        headers = call_kwargs["headers"]
        assert headers["Authorization"] == "Bearer alice_delegated_jwt"
        assert headers["X-User-ID"] == "alice@example.com"
        assert headers["X-User-Groups"] == "engineers,support"


@pytest.mark.asyncio
async def test_mcp_client_triggers_auth_challenge_on_401():
    client = MCPClient(
        "google-drive-mcp",
        transport="http",
        url="https://mcp.internal/rpc",
        required_scopes=["drive.readonly"]
    )

    mock_401 = httpx.Response(
        401,
        headers={"WWW-Authenticate": 'OAuth url="https://auth.google.com/oauth2"'},
        request=httpx.Request("POST", "https://mcp.internal/rpc")
    )

    with patch("httpx.AsyncClient.post", new_callable=AsyncMock) as mock_post:
        mock_post.return_value = mock_401

        with pytest.raises(AuthChallengeException) as exc_info:
            await client.invoke_tool(
                tool_name="list_files",
                arguments={},
                user_id="bob@example.com",
                user_token=None
            )

        assert exc_info.value.mcp_name == "google-drive-mcp"
        assert "https://auth.google.com/oauth2" in exc_info.value.auth_url
        assert "drive.readonly" in exc_info.value.required_scopes


@pytest.mark.asyncio
async def test_mcp_client_health_check_unauthenticated_success():
    client = MCPClient("search-mcp", transport="http", url="https://mcp.internal/rpc")

    mock_response = httpx.Response(
        200,
        headers={"content-type": "application/json"},
        json={"status": "SERVING", "version": "1.0.0"},
        request=httpx.Request("GET", "https://mcp.internal/health")
    )

    with patch("httpx.AsyncClient.get", new_callable=AsyncMock) as mock_get:
        mock_get.return_value = mock_response

        res = await client.check_health(health_path="/health")

        assert res["healthy"] is True
        assert res["statusCode"] == 200
        assert res["name"] == "search-mcp"
        assert res["details"]["status"] == "SERVING"

        # Verify no Authorization header when unauthenticated
        call_kwargs = mock_get.call_args.kwargs
        assert "Authorization" not in call_kwargs["headers"]


@pytest.mark.asyncio
async def test_mcp_client_health_check_authenticated_success():
    client = MCPClient("zendesk-mcp", transport="http", url="https://mcp.zendesk.internal/rpc")

    mock_response = httpx.Response(
        200,
        headers={"content-type": "application/json"},
        json={"status": "UP", "toolsReady": 5},
        request=httpx.Request("GET", "https://mcp.zendesk.internal/health")
    )

    with patch("httpx.AsyncClient.get", new_callable=AsyncMock) as mock_get:
        mock_get.return_value = mock_response

        res = await client.check_health(
            health_path="/health",
            auth_token="internal-system-token-xyz"
        )

        assert res["healthy"] is True
        assert res["statusCode"] == 200

        # Verify Authorization header with Bearer token
        call_kwargs = mock_get.call_args.kwargs
        assert call_kwargs["headers"]["Authorization"] == "Bearer internal-system-token-xyz"


@pytest.mark.asyncio
async def test_mcp_client_health_check_401_failure():
    client = MCPClient("secure-mcp", transport="http", url="https://mcp.secure.internal/rpc")

    mock_response = httpx.Response(
        401,
        headers={"content-type": "application/json"},
        json={"error": "Unauthorized"},
        request=httpx.Request("GET", "https://mcp.secure.internal/health")
    )

    with patch("httpx.AsyncClient.get", new_callable=AsyncMock) as mock_get:
        mock_get.return_value = mock_response

        res = await client.check_health(health_path="/health")

        assert res["healthy"] is False
        assert res["statusCode"] == 401
        assert "Authentication required" in res["error"]


@pytest.mark.asyncio
async def test_mcp_client_health_check_stdio():
    client = MCPClient("local-cli", transport="stdio", command="python -m tool")
    res = await client.check_health()
    assert res["healthy"] is True
    assert res["statusCode"] == 200
    assert res["transport"] == "stdio"

