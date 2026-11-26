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
from agent_worker.hooks import WorkerHookMiddleware, HookAction
from agent_worker.langgraph_runner import execute_graph_spec, GraphRunResult
from agent_worker.code_mode_validator import CodeModeValidator
from agent_worker.mcp_bridge import MCPBridge, CodeModeRunner, ApprovalInterruption, MemoryNamespace, RunContext
from agent_worker.sandbox_guard import SandboxPolicy, SandboxSecurityError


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
    hooks: Optional[Dict[str, Any]] = None
    sandbox: Optional[SandboxPolicy] = None


class ToolHealthRequest(BaseModel):
    name: str
    health_check_entrypoint: str
    base_dir: str = "."


class ToolTestRequest(BaseModel):
    name: str = "custom_tool"
    inline_code: str
    test_code: str
    timeout_seconds: int = 15
    sandbox: Optional[SandboxPolicy] = None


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


class GraphRunRequest(BaseModel):
    nodes: Dict[str, str] = Field(description="Map of node names to Python function definitions")
    edges: List[Dict[str, str]] = Field(default_factory=list, description="List of direct edges with 'from' and 'to'")
    conditional_edges: List[Dict[str, Any]] = Field(default_factory=list, description="Conditional routing edges")
    entry_point: str = Field(description="Initial starting node")
    initial_state: Dict[str, Any] = Field(default_factory=dict, description="Initial state dictionary")
    max_steps: int = Field(default=25, description="Maximum iterations before cycle abort")


class CodeModeValidateRequest(BaseModel):
    code: str


class CodeModeExecuteRequest(BaseModel):
    code: str
    mcp_servers: Dict[str, Dict[str, Any]] = Field(default_factory=dict)
    user_id: str = "system"
    user_token: Optional[str] = None
    user_groups: Optional[List[str]] = None
    approval_required_tools: List[str] = Field(default_factory=list)
    prior_journal: Optional[List[Dict[str, Any]]] = None
    session_state: Optional[Dict[str, Any]] = None
    memory_context: Optional[Dict[str, Any]] = None
    interval_context: Optional[Dict[str, Any]] = None
    timeout_seconds: int = 30
    sandbox: Optional[SandboxPolicy] = None


@app.get("/health")
async def health():
    """Cluster liveness and readiness probe for Docker / Kubernetes."""
    return {"status": "UP", "worker": "agent-worker", "version": "0.1.0"}


@app.post("/v1/tools/execute")
async def execute_tool(req: ToolExecuteRequest):
    """Executes a local Python tool in an isolated sandbox with timeout and error containment."""
    try:
        # PreTool Hook Interception
        pre_tool_res = WorkerHookMiddleware.evaluate_pre_tool(req.name, req.arguments, req.hooks)
        if pre_tool_res.action == HookAction.DENY:
            return {
                "success": False,
                "output": None,
                "error": f"PreTool hook denied execution: {pre_tool_res.reason}",
                "durationMs": 0,
                "hookAction": "DENIED",
            }
        effective_args = pre_tool_res.arguments

        if req.entrypoint:
            tool = ToolLoader.load_from_entrypoint(req.name, req.entrypoint, base_dir=req.base_dir)
        elif req.inline_code:
            tool = ToolLoader.load_from_inline_code(req.name, req.inline_code, policy=req.sandbox)
        else:
            raise HTTPException(status_code=400, detail="Either entrypoint or inline_code must be provided")

        result = await ToolSandbox.execute(tool, effective_args, timeout_seconds=req.timeout_seconds, policy=req.sandbox)

        # PostTool Hook Interception (Secret Scrubbing & Content Bounds)
        post_tool_res = WorkerHookMiddleware.evaluate_post_tool(req.name, result.output, req.hooks)
        resp = result.to_dict()

        # Head/Tail Output Virtualization (prevents oversized outputs from bloating LLM context)
        raw_output = post_tool_res.output
        if isinstance(raw_output, str) and len(raw_output) > 4096:
            lines = raw_output.splitlines()
            if len(lines) > 40:
                head = "\n".join(lines[:25])
                tail = "\n".join(lines[-15:])
                omitted = len(lines) - 40
                resp["output"] = f"{head}\n\n... [TOOL OUTPUT TRUNCATED: {omitted} lines omitted to preserve context headroom] ...\n\n{tail}"
                resp["truncated"] = True
                resp["totalLines"] = len(lines)
            else:
                resp["output"] = raw_output
                resp["truncated"] = False
        else:
            resp["output"] = raw_output
            resp["truncated"] = False

        if post_tool_res.redacted_count > 0:
            resp["redactedSecretsCount"] = post_tool_res.redacted_count
            resp["redactedTypes"] = post_tool_res.redacted_types
        return resp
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


@app.post("/v1/tools/test")
async def test_tool(req: ToolTestRequest):
    """Executes a strict pytest suite against candidate tool code in a sandbox."""
    res = await ToolSandbox.run_tests(
        tool_code=req.inline_code,
        test_code=req.test_code,
        timeout_seconds=req.timeout_seconds,
        policy=req.sandbox,
    )
    return res.to_dict()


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


@app.post("/v1/graph/run")
async def run_state_graph(req: GraphRunRequest):
    """Executes a LangGraph-compatible state graph with conditional edges and full trace instrumentation."""
    try:
        spec = {
            "nodes": req.nodes,
            "edges": req.edges,
            "conditional_edges": req.conditional_edges,
            "entry_point": req.entry_point,
        }
        res = execute_graph_spec(spec, req.initial_state, max_steps=req.max_steps)
        return res.model_dump()
    except Exception as e:
        return {
            "success": False,
            "final_state": req.initial_state,
            "execution_path": [],
            "step_count": 0,
            "duration_ms": 0.0,
            "history": [],
            "error": str(e),
        }


@app.post("/v1/code-mode/validate")
async def validate_code_mode(req: CodeModeValidateRequest):
    """Pre-flight compilation & AST security validation in < 2ms."""
    return CodeModeValidator.validate_code(req.code)


@app.post("/v1/code-mode/execute")
async def execute_code_mode(req: CodeModeExecuteRequest):
    """Executes validated Python code in an isolated scope with live MCP tool binding."""
    # 1. Pre-flight compile check
    val = CodeModeValidator.validate_code(req.code)
    if not val["valid"]:
        return {
            "success": False,
            "status": "VALIDATION_FAILED",
            "validation": val,
            "error": val["error"],
            "stdout": "",
            "stderr": val["error"],
            "durationMs": 0,
            "journal": [],
            "sessionState": req.session_state or {},
            "localVariables": None,
            "traceback": None,
            "pendingApproval": None,
        }

    # 2. Build MCP Clients
    mcp_clients: Dict[str, MCPClient] = {}
    for name, cfg in req.mcp_servers.items():
        mcp_clients[name] = MCPClient(
            name=name,
            transport=cfg.get("transport", "http"),
            url=cfg.get("url"),
            command=cfg.get("command"),
            required_scopes=cfg.get("required_scopes"),
        )

    # 3. Initialize Bridge
    bridge = MCPBridge(
        mcp_clients=mcp_clients,
        user_id=req.user_id,
        user_token=req.user_token,
        user_groups=req.user_groups,
        approval_required_tools=set(req.approval_required_tools),
        prior_journal=req.prior_journal,
    )

    # 4. Initialize Memory & RunContext
    memory_ns = None
    if req.memory_context:
        priv = req.memory_context.get("private", {})
        shared = req.memory_context.get("shared", {})
        ro_keys = set(req.memory_context.get("read_only_keys", []))
        memory_ns = MemoryNamespace(private=priv, shared=shared, read_only_keys=ro_keys)
    else:
        memory_ns = MemoryNamespace()

    run_ctx = None
    if req.interval_context:
        run_ctx = RunContext(
            interval_start=req.interval_context.get("start"),
            interval_end=req.interval_context.get("end"),
        )
    else:
        run_ctx = RunContext()

    # 5. Execute Code
    res = CodeModeRunner.execute(
        code=req.code,
        bridge=bridge,
        session_state=req.session_state,
        memory=memory_ns,
        context=run_ctx,
        timeout_seconds=req.timeout_seconds,
        sandbox_policy=req.sandbox,
    )
    res["validation"] = val
    return res

