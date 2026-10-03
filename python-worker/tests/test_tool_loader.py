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
