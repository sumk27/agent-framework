# Phase 4: Tool Harness & Hierarchical MCP Manager with Per-User Auth

## Goal
Implement the tool execution harness supporting local Python tools in an isolated sandbox, hierarchical MCP server management (Global, Group, User), JIT OAuth auth challenge, and Human-in-the-Loop gates.

## Deliverables
1. `harness/registry.py`: Unified tool catalog supporting local functions and remote MCP tools.
2. `harness/local_sandbox.py`: Subprocess/container tool runner with timeouts, memory limits, and read-only filesystem policies.
3. `harness/mcp_manager.py`: MCP client adapter supporting stdio, SSE, and HTTP transports with per-user JWT injection.
4. `harness/hitl.py`: Human-in-the-Loop approval manager emitting signals and pausing execution for sensitive actions.
5. `tests/test_tool_harness.py`: Tests for sandbox execution, MCP tool invocation, and HITL pausing.
