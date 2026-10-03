"""FastAPI HTTP Worker Node Server for Distributed Multi-Node Agent Execution.

Exposes REST endpoints for sandboxed tool execution, MCP invocation,
and pre-deployment health probing across cluster nodes.
"""

from typing import Any, Dict, List, Optional
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

from agent_worker.tool_loader import ToolLoader
from agent_worker.sandbox import ToolSandbox
from agent_worker.mcp_client import MCPClient, AuthChallengeException


app = FastAPI(
    title="Agent Platform Execution Worker",
    version="0.1.0",
    description="Stateless distributed worker node for tool sandboxing and MCP execution"
)


class ToolExecuteRequest(BaseModel):
    name: str
    entrypoint: Optional[str] = None
    inline_code: Optional[str] = None
    arguments: Dict[str, Any] = Field(default_factory=dict)
    timeout_seconds: int = 30
    base_dir: str = "."


class ToolHealthRequest(BaseModel):
    name: str
    health_check_entrypoint: str
    base_dir: str = "."


class MCPHealthRequest(BaseModel):
    name: str
    transport: str = "http"
    url: Optional[str] = None
    command: Optional[str] = None
    health_path: str = "/health"
    auth_token: Optional[str] = None


class MCPInvokeRequest(BaseModel):
    name: str
    transport: str = "http"
    url: Optional[str] = None
    command: Optional[str] = None
    tool_name: str
    arguments: Dict[str, Any] = Field(default_factory=dict)
    user_id: str = "system"
    user_token: Optional[str] = None
    user_groups: Optional[List[str]] = None
    required_scopes: Optional[List[str]] = None


@app.get("/health")
async def health():
    """Cluster liveness and readiness probe for Docker / Kubernetes."""
    return {"status": "UP", "worker": "agent-worker", "version": "0.1.0"}


@app.post("/v1/tools/execute")
async def execute_tool(req: ToolExecuteRequest):
    """Executes a local Python tool in an isolated sandbox with timeout and error containment."""
    try:
        if req.entrypoint:
            tool = ToolLoader.load_from_entrypoint(req.name, req.entrypoint, base_dir=req.base_dir)
        elif req.inline_code:
            tool = ToolLoader.load_from_inline_code(req.name, req.inline_code)
        else:
            raise HTTPException(status_code=400, detail="Either entrypoint or inline_code must be provided")

        result = await ToolSandbox.execute(tool, req.arguments, timeout_seconds=req.timeout_seconds)
        return result.to_dict()
    except Exception as e:
        return {
            "success": False,
            "output": None,
            "error": str(e),
            "durationMs": 0,
        }


@app.post("/v1/tools/health")
async def check_tool_health(req: ToolHealthRequest):
    """Probes the health entrypoint of an internal tool before deployment."""
    try:
        tool = ToolLoader.load_from_entrypoint(req.name, req.health_check_entrypoint, base_dir=req.base_dir)
        result = await ToolSandbox.execute(tool, {}, timeout_seconds=10)
        return {
            "name": req.name,
            "type": "LOCAL_TOOL",
            "healthy": result.success,
            "statusCode": 200 if result.success else 500,
            "details": result.output,
            "error": result.error,
        }
    except Exception as e:
        return {
            "name": req.name,
            "type": "LOCAL_TOOL",
            "healthy": False,
            "statusCode": 500,
            "details": None,
            "error": str(e),
        }


@app.post("/v1/mcp/health")
async def check_mcp_health(req: MCPHealthRequest):
    """Probes the health endpoint of an MCP server with or without delegated auth."""
    client = MCPClient(
        name=req.name,
        transport=req.transport,
        url=req.url,
        command=req.command,
    )
    return await client.check_health(health_path=req.health_path, auth_token=req.auth_token)


@app.post("/v1/mcp/invoke")
async def invoke_mcp(req: MCPInvokeRequest):
    """Invokes a tool on an external or remote MCP server with user identity."""
    client = MCPClient(
        name=req.name,
        transport=req.transport,
        url=req.url,
        command=req.command,
        required_scopes=req.required_scopes,
    )
    try:
        result = await client.invoke_tool(
            tool_name=req.tool_name,
            arguments=req.arguments,
            user_id=req.user_id,
            user_token=req.user_token,
            user_groups=req.user_groups,
        )
        return {"success": True, "result": result}
    except AuthChallengeException as e:
        raise HTTPException(
            status_code=401,
            detail={
                "error": "AUTH_CHALLENGE_REQUIRED",
                "mcp": e.mcp_name,
                "authUrl": e.auth_url,
                "scopes": e.required_scopes,
            }
        )
    except Exception as e:
        raise HTTPException(status_code=500, detail=str(e))
