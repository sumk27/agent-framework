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
