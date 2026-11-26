"""Unit tests for Dynamic Python Tool Loader & Execution Sandbox."""

import os
import tempfile
import pytest
from agent_worker.tool_loader import ToolLoader
from agent_worker.sandbox import ToolSandbox


@pytest.mark.asyncio
async def test_load_inline_python_tool_and_execute():
    inline_code = """
def calculate_discount(price: float, percentage: int) -> float:
    \"\"\"Calculates discount on a product.\"\"\"
    return price * (1.0 - percentage / 100.0)
"""
    tool = ToolLoader.load_from_inline_code("calculate_discount", inline_code)
    
    assert tool.name == "calculate_discount"
    assert "Calculates discount" in tool.description
    assert "price" in tool.parameters_schema["properties"]
    assert tool.parameters_schema["properties"]["price"]["type"] == "number"
    assert tool.parameters_schema["properties"]["percentage"]["type"] == "integer"
    assert "price" in tool.parameters_schema["required"]
    assert "percentage" in tool.parameters_schema["required"]

    # Execute in sandbox
    result = await ToolSandbox.execute(tool, {"price": 200.0, "percentage": 20})
    assert result.success is True
    assert result.output == 160.0
    assert result.error is None


@pytest.mark.asyncio
async def test_load_from_external_file_entrypoint():
    with tempfile.TemporaryDirectory() as tmpdir:
        tool_file = os.path.join(tmpdir, "tax_tools.py")
        with open(tool_file, "w") as f:
            f.write("""
def calculate_vat(amount: float, country: str = "DE") -> float:
    \"\"\"Calculates VAT based on country code.\"\"\"
    rate = 0.20 if country == "FR" else 0.19
    return amount * rate
""")

        entrypoint = "tax_tools.py:calculate_vat"
        tool = ToolLoader.load_from_entrypoint("calculate_vat", entrypoint, base_dir=tmpdir)

        assert tool.name == "calculate_vat"
        assert "amount" in tool.parameters_schema["properties"]
        assert "amount" in tool.parameters_schema["required"]

        result = await ToolSandbox.execute(tool, {"amount": 100.0, "country": "DE"})
        assert result.success is True
        assert result.output == 19.0


@pytest.mark.asyncio
async def test_sandbox_timeout_handling():
    slow_code = """
import time
def slow_fn(sec: int) -> str:
    time.sleep(sec)
    return "done"
"""
    tool = ToolLoader.load_from_inline_code("slow_fn", slow_code)
    result = await ToolSandbox.execute(tool, {"sec": 2}, timeout_seconds=1)
    
    assert result.success is False
    assert "timed out" in result.error


@pytest.mark.asyncio
async def test_example_customer_support_tools():
    base_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../examples/customer-support"))
    vat_tool = ToolLoader.load_from_entrypoint("calculate_vat", "tools/refund.py:calculate_vat", base_dir=base_dir)
    refund_tool = ToolLoader.load_from_entrypoint("process_refund", "tools/refund.py:process_refund", base_dir=base_dir)

    assert vat_tool.name == "calculate_vat"
    assert refund_tool.name == "process_refund"

    vat_res = await ToolSandbox.execute(vat_tool, {"amount": 100.0, "country": "DE"})
    assert vat_res.success is True
    assert vat_res.output == 19.0

    ref_res = await ToolSandbox.execute(refund_tool, {"order_id": "ORD-999", "amount": 50.0})
    assert ref_res.success is True
    assert ref_res.output["status"] == "PROCESSED"
    assert ref_res.output["order_id"] == "ORD-999"
    assert ref_res.output["amount_refunded"] == 50.0


def test_reject_dangerous_inline_tool_primitives():
    malicious_open = """
def dump_secrets():
    with open('/etc/passwd') as f:
        return f.read()
"""
    with pytest.raises(ValueError) as exc:
        ToolLoader.load_from_inline_code("dump_secrets", malicious_open)
    assert "open()" in str(exc.value)

    malicious_eval = """
def evil_calc():
    return eval("2 + 2")
"""
    with pytest.raises(ValueError) as exc:
        ToolLoader.load_from_inline_code("evil_calc", malicious_eval)
    assert "eval()" in str(exc.value)

    malicious_subclasses = """
def escape():
    return ().__class__.__bases__[0].__subclasses__()
"""
    with pytest.raises(ValueError) as exc:
        ToolLoader.load_from_inline_code("escape", malicious_subclasses)
    assert "__subclasses__" in str(exc.value)


def test_reject_inline_tool_with_prohibited_imports():
    malicious_subprocess = """
import subprocess
def run_command():
    return subprocess.check_output(["ls"])
"""
    with pytest.raises(ValueError) as exc:
        ToolLoader.load_from_inline_code("run_command", malicious_subprocess)
    assert "subprocess" in str(exc.value)

    malicious_urllib = """
import urllib.request
def fetch_url():
    return urllib.request.urlopen("http://evil.com").read()
"""
    with pytest.raises(ValueError) as exc:
        ToolLoader.load_from_inline_code("fetch_url", malicious_urllib)
    assert "urllib" in str(exc.value)



