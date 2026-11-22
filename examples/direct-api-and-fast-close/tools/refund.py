"""Refund and VAT calculation tool."""
from typing import Any, Dict

def calculate_vat(amount: float = 100.0, country_code: str = "DE", **kwargs: Any) -> Dict[str, Any]:
    rates = {"DE": 0.19, "FR": 0.20, "GB": 0.20, "US": 0.0}
    rate = rates.get(country_code.upper(), 0.15)
    return {
        "netAmount": amount,
        "vatRate": rate,
        "vatAmount": round(amount * rate, 2),
        "grossAmount": round(amount * (1 + rate), 2)
    }

def process_refund(order_id: str, amount: float, **kwargs: Any) -> Dict[str, Any]:
    return {
        "status": "REFUND_INITIATED",
        "orderId": order_id,
        "refundAmount": amount,
        "transactionId": "tx_mock_refund_9988"
    }

def health_check() -> Dict[str, Any]:
    return {"status": "HEALTHY", "tool": "refund_tools"}
