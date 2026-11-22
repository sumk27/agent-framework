package com.agentplatform.lifecycle;

import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DAGMigrationEvaluatorTest {

    private final DAGMigrationEvaluator evaluator = new DAGMigrationEvaluator();

    private AgentSpec buildSpec(String version, VersionMigrationPolicy policy, List<StepDef> steps) {
        MetadataDef metadata = new MetadataDef(
            "order-bot",
            version,
            null,
            "prod",
            "test-team",
            "Order resolution bot",
            List.of(),
            policy
        );
        return new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            metadata,
            "You are an order bot",
            null,
            null,
            Map.of("FAST_CHEAP", new ModelClassDef("openai", "gpt-4o-mini", 0.1, 1.0, 1000, List.of(), null)),
            steps,
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    @Test
    @DisplayName("PIN_TO_OLD policy forces in-flight session to remain on previous version")
    void testPinToOldPolicy() {
        StepDef step1 = new StepDef("fetch_order", "FAST_CHEAP", null, List.of(), 60);
        AgentSpec v1 = buildSpec("1.0.0", VersionMigrationPolicy.PIN_TO_OLD, List.of(step1));
        AgentSpec v2 = buildSpec("2.0.0", VersionMigrationPolicy.PIN_TO_OLD, List.of(step1));

        var decision = evaluator.evaluate(v1, v2, "fetch_order", Map.of());

        assertThat(decision.decision()).isEqualTo(DAGMigrationEvaluator.DecisionType.FALLBACK_PIN_TO_OLD);
        assertThat(decision.targetVersion()).isEqualTo("1.0.0");
        assertThat(decision.targetStepId()).isEqualTo("fetch_order");
    }

    @Test
    @DisplayName("RESTART_WITH_NEW policy restarts session from beginning on new version")
    void testRestartWithNewPolicy() {
        StepDef step1 = new StepDef("fetch_order", "FAST_CHEAP", null, List.of(), 60);
        StepDef step2 = new StepDef("triage", "FAST_CHEAP", null, List.of(), 60);

        AgentSpec v1 = buildSpec("1.0.0", VersionMigrationPolicy.PIN_TO_OLD, List.of(step1, step2));
        AgentSpec v2 = buildSpec("2.0.0", VersionMigrationPolicy.RESTART_WITH_NEW, List.of(step1, step2));

        var decision = evaluator.evaluate(v1, v2, "triage", Map.of());

        assertThat(decision.decision()).isEqualTo(DAGMigrationEvaluator.DecisionType.RESTART_FROM_START);
        assertThat(decision.targetVersion()).isEqualTo("2.0.0");
        assertThat(decision.targetStepId()).isEqualTo("fetch_order");
    }

    @Test
    @DisplayName("TRANSFER_TO_NEW transfers seamlessly when current step contract matches")
    void testTransferToNewMatchingStep() {
        StepDef step1 = new StepDef("fetch_order", "FAST_CHEAP", null, List.of(), 60);
        StepDef step2 = new StepDef("triage", "FAST_CHEAP", null, List.of(), 60);
        StepDef step3New = new StepDef("notify_sms", "FAST_CHEAP", null, List.of(), 60);

        AgentSpec v1 = buildSpec("1.0.0", VersionMigrationPolicy.PIN_TO_OLD, List.of(step1, step2));
        AgentSpec v2 = buildSpec("2.0.0", VersionMigrationPolicy.TRANSFER_TO_NEW, List.of(step1, step2, step3New));

        var decision = evaluator.evaluate(v1, v2, "triage", Map.of());

        assertThat(decision.decision()).isEqualTo(DAGMigrationEvaluator.DecisionType.CONTINUE_CURRENT_STEP);
        assertThat(decision.targetVersion()).isEqualTo("2.0.0");
        assertThat(decision.targetStepId()).isEqualTo("triage");
    }

    @Test
    @DisplayName("TRANSFER_TO_NEW falls back to PIN_TO_OLD when current step was removed in new spec")
    void testTransferToNewDeletedStepFallback() {
        StepDef step1 = new StepDef("fetch_order", "FAST_CHEAP", null, List.of(), 60);
        StepDef step2Old = new StepDef("old_triage", "FAST_CHEAP", null, List.of(), 60);
        StepDef step2New = new StepDef("rearchitected_triage", "FAST_CHEAP", null, List.of(), 60);

        AgentSpec v1 = buildSpec("1.0.0", VersionMigrationPolicy.PIN_TO_OLD, List.of(step1, step2Old));
        AgentSpec v2 = buildSpec("2.0.0", VersionMigrationPolicy.TRANSFER_TO_NEW, List.of(step1, step2New));

        var decision = evaluator.evaluate(v1, v2, "old_triage", Map.of());

        assertThat(decision.decision()).isEqualTo(DAGMigrationEvaluator.DecisionType.FALLBACK_PIN_TO_OLD);
        assertThat(decision.targetVersion()).isEqualTo("1.0.0");
        assertThat(decision.reason()).contains("does not exist in new version");
    }

    @Test
    @DisplayName("TRANSFER_TO_NEW falls back to PIN_TO_OLD when step switched between directTool and LLM")
    void testTransferToNewIncompatibleExecutionMode() {
        StepDef step1Old = new StepDef("lookup", null, null, List.of(), 60, null, null, null, "order_query", null);
        StepDef step1New = new StepDef("lookup", "FAST_CHEAP", null, List.of(), 60, null, null, null, null, null);

        AgentSpec v1 = buildSpec("1.0.0", VersionMigrationPolicy.PIN_TO_OLD, List.of(step1Old));
        AgentSpec v2 = buildSpec("2.0.0", VersionMigrationPolicy.TRANSFER_TO_NEW, List.of(step1New));

        var decision = evaluator.evaluate(v1, v2, "lookup", Map.of());

        assertThat(decision.decision()).isEqualTo(DAGMigrationEvaluator.DecisionType.FALLBACK_PIN_TO_OLD);
        assertThat(decision.targetVersion()).isEqualTo("1.0.0");
        assertThat(decision.reason()).contains("changed execution mode");
    }
}
