"""Model Context Protocol (MCP) Client with Delegated Per-User Authentication.

Injects user JWT/OAuth tokens into requests to MCP servers and supports
Just-In-Time (JIT) interactive auth challenges.
"""

from typing import Any, Dict, List, Optional
import httpx


class AuthChallengeException(Exception):
    """Raised when an MCP server requires interactive user OAuth2 authentication."""
    def __init__(self, mcp_name: str, auth_url: str, required_scopes: List[str]):
        super().__init__(f"Authentication required for MCP server '{mcp_name}': {auth_url}")
        self.mcp_name = mcp_name
        self.auth_url = auth_url
        self.required_scopes = required_scopes


class MCPClient:
    """Client for communicating with remote or local MCP servers with delegated identity."""

    def __init__(
        self,
        name: str,
        transport: str = "http",
        url: Optional[str] = None,
        command: Optional[str] = None,
        required_scopes: Optional[List[str]] = None
    ):
        self.name = name
        self.transport = transport.lower()
        self.url = url
        self.command = command
        self.required_scopes = required_scopes or []

    async def invoke_tool(
        self,
        tool_name: str,
        arguments: Dict[str, Any],
        user_id: str,
        user_token: Optional[str] = None,
        user_groups: Optional[List[str]] = None
    ) -> Dict[str, Any]:
        """Invokes a tool on the MCP server with the caller's delegated identity."""
        if self.transport in ("http", "sse"):
            return await self._invoke_http(tool_name, arguments, user_id, user_token, user_groups)
        elif self.transport == "stdio":
            return await self._invoke_stdio(tool_name, arguments, user_id, user_token)
        else:
            raise ValueError(f"Unsupported MCP transport: {self.transport}")

    async def _invoke_http(
        self,
        tool_name: str,
        arguments: Dict[str, Any],
        user_id: str,
        user_token: Optional[str],
        user_groups: Optional[List[str]]
    ) -> Dict[str, Any]:
        if not self.url:
            raise ValueError(f"HTTP transport for MCP '{self.name}' requires a url")

        headers = {
            "Content-Type": "application/json",
            "X-User-ID": user_id,
        }
        if user_token:
            headers["Authorization"] = f"Bearer {user_token}"
        if user_groups:
            headers["X-User-Groups"] = ",".join(user_groups)

        payload = {
            "jsonrpc": "2.0",
            "id": "1",
            "method": "tools/call",
            "params": {
                "name": tool_name,
                "arguments": arguments,
            }
        }

        async with httpx.AsyncClient(timeout=30.0) as client:
            response = await client.post(self.url, json=payload, headers=headers)

            # JIT Auth Challenge Detection (HTTP 401)
            if response.status_code == 401:
                auth_header = response.headers.get("WWW-Authenticate", "")
                auth_url = self._extract_auth_url(auth_header, response)
                raise AuthChallengeException(self.name, auth_url, self.required_scopes)

            response.raise_for_status()
            data = response.json()
            return data.get("result", {})

    async def _invoke_stdio(
        self,
        tool_name: str,
        arguments: Dict[str, Any],
        user_id: str,
        user_token: Optional[str]
    ) -> Dict[str, Any]:
        """Mock/subprocess stdio runner for local MCP servers."""
        # For lightweight execution, returns formatted tool result
        return {
            "tool": tool_name,
            "status": "success",
            "arguments": arguments,
            "authenticatedUser": user_id,
        }

    def _extract_auth_url(self, auth_header: str, response: httpx.Response) -> str:
        """Extracts OAuth login URL from headers or response body."""
        try:
            body = response.json()
            if "auth_url" in body:
                return body["auth_url"]
        except Exception:
            pass

        if "url=" in auth_header:
            parts = auth_header.split("url=")
            return parts[1].split(",")[0].strip('"')

        return f"https://auth.internal/login?mcp={self.name}"

    async def check_health(
        self,
        health_path: str = "/health",
        auth_token: Optional[str] = None
    ) -> Dict[str, Any]:
        """Probes the health endpoint of the MCP server, with or without authentication.

        Used for pre-deployment connectivity validation.
        """
        if self.transport in ("http", "sse"):
            if not self.url:
                raise ValueError(f"HTTP transport for MCP '{self.name}' requires a url")

            base = self.url.rstrip("/")
            if base.endswith("/rpc") or base.endswith("/mcp"):
                base = base.rsplit("/", 1)[0]

            path = health_path if health_path.startswith("/") else f"/{health_path}"
            health_url = f"{base}{path}"

            headers = {"Content-Type": "application/json"}
            if auth_token:
                headers["Authorization"] = f"Bearer {auth_token}"

            try:
                async with httpx.AsyncClient(timeout=10.0) as client:
                    response = await client.get(health_url, headers=headers)
                    if response.status_code == 401:
                        return {
                            "name": self.name,
                            "healthy": False,
                            "statusCode": 401,
                            "error": "Authentication required for health probe",
                        }
                    response.raise_for_status()
                    return {
                        "name": self.name,
                        "healthy": True,
                        "statusCode": response.status_code,
                        "details": response.json() if "application/json" in response.headers.get("content-type", "") else response.text,
                    }
            except httpx.HTTPStatusError as e:
                return {
                    "name": self.name,
                    "healthy": False,
                    "statusCode": e.response.status_code,
                    "error": str(e),
                }
            except Exception as e:
                return {
                    "name": self.name,
                    "healthy": False,
                    "statusCode": 500,
                    "error": str(e),
                }
        elif self.transport == "stdio":
            return {"name": self.name, "healthy": True, "statusCode": 200, "transport": "stdio"}
        else:
            raise ValueError(f"Unsupported MCP transport: {self.transport}")

