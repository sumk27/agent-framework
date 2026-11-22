"""Order database lookup tool."""
from typing import Any, Dict

def lookup_order(order_id: str = "ORD-12345", **kwargs: Any) -> Dict[str, Any]:
    return {
        "orderId": order_id,
        "status": "DELIVERED",
        "deliveredAt": "2026-11-20T10:30:00Z",
        "carrier": "FedEx",
        "trackingNumber": "TRK-9876543210"
    }

def health_check() -> Dict[str, Any]:
    return {"status": "HEALTHY", "tool": "lookup_order"}
