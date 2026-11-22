package com.agentplatform.orchestration.workflow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StateTreeTest {

    @Test
    @DisplayName("Retool-style: Resolves context variables and metadata")
    void testContextResolution() {
        StateTree stateTree = new StateTree("run-123", "finance-agent", "user-456", "token-xyz", null);
        stateTree.setContextVariable("tenantId", "tenant-alpha");

        assertThat(stateTree.resolvePath("context.runId")).isEqualTo("run-123");
        assertThat(stateTree.resolvePath("context.agentName")).isEqualTo("finance-agent");
        assertThat(stateTree.resolvePath("context.userId")).isEqualTo("user-456");
        assertThat(stateTree.resolvePath("context.tenantId")).isEqualTo("tenant-alpha");

        String resolved = stateTree.resolveText("Starting {{ context.agentName }} for user {{ context.userId }} (run: {{ context.runId }})");
        assertThat(resolved).isEqualTo("Starting finance-agent for user user-456 (run: run-123)");
    }

    @Test
    @DisplayName("Retool-style: Parses JSON step output and navigates nested properties")
    void testStructuredStepOutputResolution() {
        StateTree stateTree = new StateTree("run-123", "order-agent");

        String orderJson = """
            {
              "orderId": "ORD-9912",
              "customer": {
                "name": "Alice Smith",
                "email": "alice@example.com"
              },
              "total": 149.95,
              "currency": "EUR"
            }
            """;
        stateTree.recordStepOutput("lookup_order", orderJson);

        assertThat(stateTree.resolvePath("steps.lookup_order.status")).isEqualTo("COMPLETED");
        assertThat(stateTree.resolvePath("steps.lookup_order.output.orderId")).isEqualTo("ORD-9912");
        assertThat(stateTree.resolvePath("steps.lookup_order.output.customer.name")).isEqualTo("Alice Smith");
        assertThat(stateTree.resolvePath("steps.lookup_order.output.customer.email")).isEqualTo("alice@example.com");
        assertThat(stateTree.resolvePath("steps.lookup_order.output.total")).isEqualTo(149.95);

        String template = "Notify {{ steps.lookup_order.output.customer.name }} for order {{ steps.lookup_order.output.orderId }} of {{ steps.lookup_order.output.total }} {{ steps.lookup_order.output.currency }}";
        assertThat(stateTree.resolveText(template))
            .isEqualTo("Notify Alice Smith for order ORD-9912 of 149.95 EUR");
    }

    @Test
    @DisplayName("Retool-style: Resolves array index bracket navigation")
    void testArrayIndexBracketNavigation() {
        StateTree stateTree = new StateTree("run-456", "inventory-agent");

        String itemsJson = """
            [
              {"sku": "SKU-A", "qty": 10},
              {"sku": "SKU-B", "qty": 3}
            ]
            """;
        stateTree.recordStepOutput("fetch_inventory", itemsJson);

        assertThat(stateTree.resolvePath("steps.fetch_inventory.output[0].sku")).isEqualTo("SKU-A");
        assertThat(stateTree.resolvePath("steps.fetch_inventory.output[0].qty")).isEqualTo(10);
        assertThat(stateTree.resolvePath("steps.fetch_inventory.output[1].sku")).isEqualTo("SKU-B");
        assertThat(stateTree.resolvePath("steps.fetch_inventory.output[1].qty")).isEqualTo(3);
        assertThat(stateTree.resolvePath("steps.fetch_inventory.output[99]")).isNull();
    }

    @Test
    @DisplayName("Retool-style: Exact expression preserves native Object types (Number, Boolean, Map)")
    void testExactExpressionTypePreservation() {
        StateTree stateTree = new StateTree("run-789", "tax-agent");

        String json = """
            {
              "approved": true,
              "rate": 0.19,
              "metadata": { "region": "EU" }
            }
            """;
        stateTree.recordStepOutput("tax_calc", json);

        Object rateVal = stateTree.resolveValue("{{ steps.tax_calc.output.rate }}");
        assertThat(rateVal).isInstanceOf(Double.class).isEqualTo(0.19);

        Object approvedVal = stateTree.resolveValue("{{ steps.tax_calc.output.approved }}");
        assertThat(approvedVal).isInstanceOf(Boolean.class).isEqualTo(true);

        Object metaVal = stateTree.resolveValue("{{ steps.tax_calc.output.metadata }}");
        assertThat(metaVal).isInstanceOf(Map.class);
    }

    @Test
    @DisplayName("Retool-style: Resolves nested Map parameters in tool argument dictionaries")
    void testResolveMap() {
        StateTree stateTree = new StateTree("run-100", "refund-agent", "usr-1", null, null);
        stateTree.recordStepOutput("order_step", "{\"orderId\": \"ORD-777\", \"amount\": 250.0}");

        Map<String, Object> inputArgs = Map.of(
            "orderId", "{{ steps.order_step.output.orderId }}",
            "refundAmount", "{{ steps.order_step.output.amount }}",
            "userId", "{{ context.userId }}",
            "reason", "Customer requested cancellation for {{ steps.order_step.output.orderId }}"
        );

        Map<String, Object> resolved = stateTree.resolveMap(inputArgs);
        assertThat(resolved.get("orderId")).isEqualTo("ORD-777");
        assertThat(resolved.get("refundAmount")).isEqualTo(250.0);
        assertThat(resolved.get("userId")).isEqualTo("usr-1");
        assertThat(resolved.get("reason")).isEqualTo("Customer requested cancellation for ORD-777");
    }

    @Test
    @DisplayName("Gracefully handles non-JSON plain text outputs, missing paths, and nulls")
    void testGracefulFallback() {
        StateTree stateTree = new StateTree("run-200", "text-agent");
        stateTree.recordStepOutput("text_step", "Order processed successfully!");

        assertThat(stateTree.resolvePath("steps.text_step.output")).isEqualTo("Order processed successfully!");
        assertThat(stateTree.resolvePath("steps.text_step.raw")).isEqualTo("Order processed successfully!");
        assertThat(stateTree.resolvePath("steps.non_existent.output")).isNull();
        assertThat(stateTree.resolvePath("")).isNull();

        String res = stateTree.resolveText("Result: {{ steps.text_step.output }} | Missing: {{ steps.missing.value }}");
        assertThat(res).isEqualTo("Result: Order processed successfully! | Missing: ");
    }

    @Test
    @DisplayName("State tree snapshot includes context and steps")
    void testGetSnapshot() {
        StateTree stateTree = new StateTree("run-300", "snapshot-agent", "u1", "tok", null);
        stateTree.recordStepOutput("s1", "{\"ok\": true}");

        Map<String, Object> snapshot = stateTree.getSnapshot();
        assertThat(snapshot).containsKey("context");
        assertThat(snapshot).containsKey("steps");

        Object stepsObj = snapshot.get("steps");
        assertThat(stepsObj).isInstanceOf(Map.class);
    }
}
