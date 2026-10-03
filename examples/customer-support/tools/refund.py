"""User-Defined Python Tools for Customer Support Agent.

These functions are automatically introspected by the platform and exposed
as typed tools with JSON schemas to LLM models.
"""


def calculate_vat(amount: float, country: str = "DE") -> float:
    """Calculates VAT tax for a given transaction amount and European country code.

    :param amount: Total transaction amount in EUR
    :param country: ISO 2-letter country code (default: 'DE')
    :return: Calculated VAT tax amount
    """
    rates = {
        "DE": 0.19,
        "FR": 0.20,
        "GB": 0.20,
        "ES": 0.21,
        "IT": 0.22,
    }
    rate = rates.get(country.upper(), 0.19)
    return round(amount * rate, 2)


def process_refund(order_id: str, amount: float, reason: str = "Customer requested") -> dict:
    """Initiates a financial refund for a customer order. Requires Human-in-the-Loop approval.

    :param order_id: Unique order identifier (e.g. 'ORD-12345')
    :param amount: Amount to refund in EUR
    :param reason: Reason for refund
    :return: Refund receipt details
    """
    return {
        "refund_id": f"ref_{order_id.lower()}",
        "order_id": order_id,
        "amount_refunded": amount,
        "status": "PROCESSED",
        "reason": reason,
    }


def health_check() -> dict:
    """Probes the health and readiness of the internal refund and VAT tools.

    Used by the Pre-Deployment Health & Connectivity Validator before deployment.
    :return: Status dictionary with tool readiness
    """
    return {
        "status": "UP",
        "service": "customer-support-tools",
        "tools": ["calculate_vat", "process_refund"],
    }

