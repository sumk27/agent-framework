import pytest
from agent_worker.sandbox import ToolSandbox


@pytest.mark.asyncio
async def test_sandbox_run_tests_success():
    tool_code = """
def calculate_vat(amount: float, rate: float = 0.20) -> dict:
    if amount < 0:
        raise ValueError("Amount cannot be negative")
    vat = round(amount * rate, 2)
    return {"amount": amount, "vat": vat, "total": round(amount + vat, 2)}
"""

    test_code = """
def test_calculate_vat_basic():
    res = calculate_vat(100.0)
    assert res["vat"] == 20.0
    assert res["total"] == 120.0

def test_calculate_vat_negative():
    import pytest
    with pytest.raises(ValueError):
        calculate_vat(-10.0)
"""

    result = await ToolSandbox.run_tests(tool_code, test_code, timeout_seconds=10)
    assert result.passed is True
    assert result.total_tests == 2
    assert result.passed_tests == 2
    assert result.failed_tests == 0
    assert result.traceback == ""


@pytest.mark.asyncio
async def test_sandbox_run_tests_failure():
    tool_code = """
def buggy_func(x: int) -> int:
    return x + 1
"""

    test_code = """
def test_buggy_func():
    assert buggy_func(2) == 5
"""

    result = await ToolSandbox.run_tests(tool_code, test_code, timeout_seconds=10)
    assert result.passed is False
    assert result.total_tests == 1
    assert result.failed_tests == 1
    assert "assert 3 == 5" in result.traceback or "AssertionError" in result.traceback
