import pytest
from typing import Any, Dict
from agent_worker.code_mode_validator import CodeModeValidator
from agent_worker.mcp_bridge import MCPBridge, CodeModeRunner, ApprovalInterruption, MemoryNamespace, RunContext, ReadOnlyDict
from agent_worker.mcp_client import MCPClient


class DummyMCPClient(MCPClient):
    def __init__(self, name: str, mock_responses: Dict[str, Any]):
        super().__init__(name=name, transport="http", url="http://dummy:8000")
        self.mock_responses = mock_responses
        self.invocations = []

    async def invoke_tool(self, tool_name: str, arguments: Dict[str, Any], user_id: str, user_token=None, user_groups=None):
        self.invocations.append({"tool": tool_name, "args": arguments})
        if tool_name in self.mock_responses:
            resp = self.mock_responses[tool_name]
            if callable(resp):
                return resp(arguments)
            return resp
        return {"status": "ok", "echo": arguments}


def test_validator_syntax_valid():
    code = """
import json
import math

data = {"items": [1, 2, 3]}
res = sum(data["items"])
print(f"Total: {res}")
"""
    result = CodeModeValidator.validate_code(code)
    assert result["valid"] is True
    assert result["stage"] == "ALLOWED"
    assert result["error"] is None


def test_validator_syntax_error():
    code = """
def broken_fn(
    print("missing closing paren")
"""
    result = CodeModeValidator.validate_code(code)
    assert result["valid"] is False
    assert result["stage"] == "SYNTAX_ERROR"
    assert "SyntaxError" in result["error"]
    assert result["line"] is not None


def test_validator_security_forbidden_import():
    code = """
import os
os.system("rm -rf /")
"""
    result = CodeModeValidator.validate_code(code)
    assert result["valid"] is False
    assert result["stage"] == "SECURITY_VIOLATION"
    assert "os" in result["error"]


def test_validator_security_forbidden_builtin():
    code = """
payload = "__import__('os').system('ls')"
eval(payload)
"""
    result = CodeModeValidator.validate_code(code)
    assert result["valid"] is False
    assert result["stage"] == "SECURITY_VIOLATION"
    assert "eval" in result["error"]


def test_validator_security_forbidden_dunder():
    code = """
x = [].__class__.__bases__[0].__subclasses__()
"""
    result = CodeModeValidator.validate_code(code)
    assert result["valid"] is False
    assert result["stage"] == "SECURITY_VIOLATION"
    assert "__class__" in result["error"] or "__subclasses__" in result["error"]


def test_validator_extract_mcp_calls():
    code = """
orders = mcp.postgres.query(sql="SELECT * FROM orders")
for o in orders:
    mcp.slack.send_message(channel="#alerts", text=f"Order {o['id']}")
"""
    result = CodeModeValidator.validate_code(code)
    assert result["valid"] is True
    assert len(result["mcp_calls"]) == 2
    assert result["mcp_calls"][0] == {"service": "postgres", "tool": "query", "line": 2}
    assert result["mcp_calls"][1] == {"service": "slack", "tool": "send_message", "line": 4}


def test_mcp_bridge_execution_and_stdout():
    db_client = DummyMCPClient("postgres", {
        "query": [{"id": 101, "amount": 250}, {"id": 102, "amount": 1500}]
    })
    slack_client = DummyMCPClient("slack", {
        "send_message": {"sent": True}
    })

    bridge = MCPBridge(
        mcp_clients={"postgres": db_client, "slack": slack_client},
        user_id="alice"
    )

    code = """
orders = mcp.postgres.query(sql="SELECT * FROM orders")
vip_orders = [o for o in orders if o["amount"] > 1000]

for v in vip_orders:
    mcp.slack.send_message(channel="#vip", text=f"VIP order: {v['id']}")

print(f"Processed {len(orders)} orders, flagged {len(vip_orders)} VIPs.")
"""

    res = CodeModeRunner.execute(code, bridge)
    assert res["success"] is True
    assert res["status"] == "COMPLETED"
    assert "Processed 2 orders, flagged 1 VIPs." in res["stdout"]
    assert len(db_client.invocations) == 1
    assert len(slack_client.invocations) == 1
    assert len(bridge.journal) == 2


def test_mcp_bridge_approval_interruption():
    stripe_client = DummyMCPClient("stripe", {
        "refund": {"refund_id": "ref_123"}
    })

    bridge = MCPBridge(
        mcp_clients={"stripe": stripe_client},
        user_id="bob",
        approval_required_tools={"stripe.refund"}
    )

    code = """
print("Initiating refund")
mcp.stripe.refund(charge_id="ch_999", amount=500)
print("Refund finished")
"""

    res = CodeModeRunner.execute(code, bridge)
    assert res["success"] is False
    assert res["status"] == "WAITING_APPROVAL"
    assert res["pendingApproval"] is not None
    assert res["pendingApproval"]["service"] == "stripe"
    assert res["pendingApproval"]["tool"] == "refund"
    assert res["pendingApproval"]["arguments"]["amount"] == 500
    assert len(stripe_client.invocations) == 0  # Blocked before invocation!


def test_mcp_bridge_idempotent_journal_replay():
    db_client = DummyMCPClient("postgres", {
        "query": [{"id": 1}]
    })
    stripe_client = DummyMCPClient("stripe", {
        "refund": {"refund_id": "ref_999"}
    })

    # Prior journal has memoized db.query call
    prior_journal = [
        {"service": "postgres", "tool": "query", "args": {"sql": "SELECT 1"}, "result": [{"id": 1}]}
    ]

    bridge = MCPBridge(
        mcp_clients={"postgres": db_client, "stripe": stripe_client},
        prior_journal=prior_journal
    )

    code = """
res = mcp.postgres.query(sql="SELECT 1")
mcp.stripe.refund(id=res[0]["id"])
"""

    res = CodeModeRunner.execute(code, bridge)
    assert res["success"] is True
    # db.query was memoized, so client was never invoked again!
    assert len(db_client.invocations) == 0
    # stripe was not in prior journal, so it executed
    assert len(stripe_client.invocations) == 1


def test_code_mode_runner_exception_captures_local_vars():
    bridge = MCPBridge(mcp_clients={})
    code = """
a = 10
b = 0
data = {"status": "ACTIVE"}
c = a / b
"""
    res = CodeModeRunner.execute(code, bridge)
    assert res["success"] is False
    assert res["status"] == "FAILED"
    assert "ZeroDivisionError" in res["error"]
    assert res["localVariables"] is not None
    assert "a" in res["localVariables"]
    assert res["localVariables"]["a"] == "10"
    assert "data" in res["localVariables"]


def test_code_mode_memory_private_and_shared_read_write():
    bridge = MCPBridge(mcp_clients={})
    memory = MemoryNamespace(
        private={"last_run": "2026-11-23T00:00:00Z", "counter": 5},
        shared={"team_board": {"status": "GREEN"}},
        read_only_keys=set()
    )
    code = """
memory.private["counter"] += 1
memory.private["new_note"] = "processed"
memory.shared["team_board"]["status"] = "YELLOW"
print(f"Updated counter: {memory.private['counter']}")
"""
    res = CodeModeRunner.execute(code, bridge, memory=memory)
    assert res["success"] is True
    assert "Updated counter: 6" in res["stdout"]
    assert res["memoryState"]["private"]["counter"] == 6
    assert res["memoryState"]["private"]["new_note"] == "processed"
    assert res["memoryState"]["shared"]["team_board"]["status"] == "YELLOW"


def test_code_mode_memory_read_only_protection():
    bridge = MCPBridge(mcp_clients={})
    memory = MemoryNamespace(
        private={"agent_id": "auditor-1"},
        shared={"infra_incidents": {"sev1_count": 0}},
        read_only_keys={"infra_incidents"}
    )
    code = """
# Reading is allowed
count = memory.shared["infra_incidents"]["sev1_count"]
# Writing must fail!
memory.shared["infra_incidents"]["sev1_count"] = 99
"""
    res = CodeModeRunner.execute(code, bridge, memory=memory)
    assert res["success"] is False
    assert "PermissionError" in res["error"]
    assert "READ_ONLY" in res["error"]


def test_code_mode_memory_unclaimed_key_isolation():
    bridge = MCPBridge(mcp_clients={})
    memory = MemoryNamespace(
        private={"agent_id": "auditor-1"},
        shared={"allowed_topic": {"val": 123}},
        read_only_keys=set()
    )
    code = """
# Attempting to access an un-mounted / un-claimed shared memory
secret = memory.shared["finance_payroll"]["bonus"]
"""
    res = CodeModeRunner.execute(code, bridge, memory=memory)
    assert res["success"] is False
    assert "KeyError" in res["error"]
    assert "finance_payroll" in res["error"]


def test_code_mode_context_airflow_interval():
    bridge = MCPBridge(mcp_clients={})
    ctx = RunContext(
        interval_start="2026-11-24T00:00:00Z",
        interval_end="2026-11-24T01:00:00Z"
    )
    code = """
start = context.interval.start
end = context.interval.end
print(f"Processing window: {start} -> {end}")
"""
    res = CodeModeRunner.execute(code, bridge, context=ctx)
    assert res["success"] is True
    assert "Processing window: 2026-11-24T00:00:00Z -> 2026-11-24T01:00:00Z" in res["stdout"]


def test_code_mode_group_section_hierarchical_access():
    bridge = MCPBridge(mcp_clients={})
    memory = MemoryNamespace(
        private={"agent_id": "sre-lead"},
        shared={
            "sre-team/infra-incidents": {"status": "OPEN", "sev": 1},
            "sec-ops/cve-alerts": {"cve_id": "CVE-2026-9999"}
        },
        read_only_keys={"sec-ops/cve-alerts"}
    )
    code = """
# 1. Mutate own group board via memory.group['sre-team']['infra-incidents']
memory.group["sre-team"]["infra-incidents"]["status"] = "TRIAGED"

# 2. Read cross-group board via memory.group
cve = memory.group["sec-ops"]["cve-alerts"]["cve_id"]

# 3. Direct path access syntax sugar
status = memory["sre-team/infra-incidents"]["status"]

print(f"Incident is {status}, Alert is {cve}")
"""
    res = CodeModeRunner.execute(code, bridge, memory=memory)
    assert res["success"] is True
    assert "Incident is TRIAGED, Alert is CVE-2026-9999" in res["stdout"]
    assert res["memoryState"]["shared"]["sre-team/infra-incidents"]["status"] == "TRIAGED"


def test_code_mode_group_unauthorized_group_keyerror():
    bridge = MCPBridge(mcp_clients={})
    memory = MemoryNamespace(
        private={"agent_id": "marketing-bot"},
        shared={"marketing/campaigns": {"active": True}},
        read_only_keys=set()
    )
    code = """
# Attempting to access an unmounted group section raises KeyError
data = memory.group["finance"]["salary-report"]
"""
    res = CodeModeRunner.execute(code, bridge, memory=memory)
    assert res["success"] is False
    assert "KeyError" in res["error"]
    assert "finance" in res["error"]


def test_validator_urllib_and_banned_modules():
    # 1. urllib.request is banned
    res1 = CodeModeValidator.validate_code("import urllib.request\nurllib.request.urlopen('http://evil.com')")
    assert res1["valid"] is False
    assert "urllib" in res1["error"]

    # 2. from urllib import request is banned
    res2 = CodeModeValidator.validate_code("from urllib import request\nrequest.urlopen('http://evil.com')")
    assert res2["valid"] is False
    assert "urllib" in res2["error"]

    # 3. from urllib.request import urlopen is banned
    res3 = CodeModeValidator.validate_code("from urllib.request import urlopen\nurlopen('http://evil.com')")
    assert res3["valid"] is False
    assert "urllib" in res3["error"]

    # 4. plain urllib is banned
    res4 = CodeModeValidator.validate_code("import urllib\nprint(urllib)")
    assert res4["valid"] is False
    assert "urllib" in res4["error"]

    # 5. urllib.parse is allowed
    res5 = CodeModeValidator.validate_code("import urllib.parse\np = urllib.parse.urlparse('https://example.com')")
    assert res5["valid"] is True

    # 6. from urllib.parse import urlparse is allowed
    res6 = CodeModeValidator.validate_code("from urllib.parse import urlparse\np = urlparse('https://example.com')")
    assert res6["valid"] is True

    # 7. subprocess and other banned modules are rejected
    for mod in ["subprocess", "socket", "ctypes", "multiprocessing", "pickle"]:
        r = CodeModeValidator.validate_code(f"import {mod}")
        assert r["valid"] is False
        assert "prohibited" in r["error"] or mod in r["error"]

