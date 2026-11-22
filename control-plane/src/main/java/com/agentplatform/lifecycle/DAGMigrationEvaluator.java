package com.agentplatform.lifecycle;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.StepDef;
import com.agentplatform.spec.model.VersionMigrationPolicy;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Intelligent DAG Migration Evaluator.
 * Evaluates live session state transitions between an in-flight AgentSpec version
 * and a newly deployed AgentSpec version according to VersionMigrationPolicy.
 *
 * Implements balanced, deterministic reconciliation:
 * - Checks step existence and execution contract compatibility.
 * - Handles steps inserted before vs. after the current in-flight step.
 * - Safely falls back to PIN_TO_OLD if structural conflicts would cause mid-flight crashes.
 */
public class DAGMigrationEvaluator {

    public enum DecisionType {
        /** Continue current step execution on the new version (contracts match). */
        CONTINUE_CURRENT_STEP,
        /** Advance to the target/next step in the new DAG. */
        TRANSFER_TO_NEXT_STEP,
        /** Restart the workflow from Step 1 on the new version. */
        RESTART_FROM_START,
        /** Fallback to the old version (drain) to preserve session integrity. */
        FALLBACK_PIN_TO_OLD
    }

    public record MigrationDecision(
        DecisionType decision,
        String targetVersion,
        @Nullable String targetStepId,
        String reason
    ) {}

    public MigrationDecision evaluate(
        AgentSpec oldSpec,
        AgentSpec newSpec,
        @Nullable String currentStepId,
        Map<String, Object> sessionContext
    ) {
        VersionMigrationPolicy policy = newSpec.migrationPolicy();

        // 1. PIN_TO_OLD Policy: Always keep the session pinned to the old version
        if (policy == VersionMigrationPolicy.PIN_TO_OLD) {
            return new MigrationDecision(
                DecisionType.FALLBACK_PIN_TO_OLD,
                oldSpec.metadata().version(),
                currentStepId,
                "Policy is PIN_TO_OLD: session remains pinned to version " + oldSpec.metadata().version()
            );
        }

        // 2. RESTART_WITH_NEW Policy: Discard intermediate progress and restart from Step 1 on new version
        if (policy == VersionMigrationPolicy.RESTART_WITH_NEW) {
            String firstStepId = newSpec.steps().isEmpty() ? null : newSpec.steps().getFirst().id();
            return new MigrationDecision(
                DecisionType.RESTART_FROM_START,
                newSpec.metadata().version(),
                firstStepId,
                "Policy is RESTART_WITH_NEW: session restarted from beginning on version " + newSpec.metadata().version()
            );
        }

        // 3. TRANSFER_TO_NEW Policy: Live state transfer
        if (currentStepId == null) {
            String firstStepId = newSpec.steps().isEmpty() ? null : newSpec.steps().getFirst().id();
            return new MigrationDecision(
                DecisionType.TRANSFER_TO_NEXT_STEP,
                newSpec.metadata().version(),
                firstStepId,
                "Session has not started execution: starting at first step of version " + newSpec.metadata().version()
            );
        }

        Optional<StepDef> oldStepOpt = oldSpec.steps().stream()
            .filter(s -> s.id().equals(currentStepId))
            .findFirst();

        Optional<StepDef> newStepOpt = newSpec.steps().stream()
            .filter(s -> s.id().equals(currentStepId))
            .findFirst();

        // Case A: Current step was removed or renamed in newSpec
        if (newStepOpt.isEmpty()) {
            return new MigrationDecision(
                DecisionType.FALLBACK_PIN_TO_OLD,
                oldSpec.metadata().version(),
                currentStepId,
                "Step '" + currentStepId + "' does not exist in new version " + newSpec.metadata().version() +
                    ". Falling back to PIN_TO_OLD to avoid mid-session crash."
            );
        }

        StepDef newStep = newStepOpt.get();
        StepDef oldStep = oldStepOpt.orElse(null);

        // Case B: Step contract incompatibility (e.g. directTool changed or swapped to LLM)
        if (oldStep != null) {
            boolean oldIsDirect = oldStep.directTool() != null && !oldStep.directTool().isBlank();
            boolean newIsDirect = newStep.directTool() != null && !newStep.directTool().isBlank();

            if (oldIsDirect != newIsDirect) {
                return new MigrationDecision(
                    DecisionType.FALLBACK_PIN_TO_OLD,
                    oldSpec.metadata().version(),
                    currentStepId,
                    "Step '" + currentStepId + "' changed execution mode (directTool vs LLM) between versions. Falling back to PIN_TO_OLD."
                );
            }

            if (oldIsDirect && !Objects.equals(oldStep.directTool(), newStep.directTool())) {
                return new MigrationDecision(
                    DecisionType.FALLBACK_PIN_TO_OLD,
                    oldSpec.metadata().version(),
                    currentStepId,
                    "Step '" + currentStepId + "' directTool changed from '" + oldStep.directTool() + "' to '" + newStep.directTool() + "'. Falling back to PIN_TO_OLD."
                );
            }
        }

        // Case C: Preceding steps inserted before current step in newSpec
        int newStepIdx = newSpec.steps().indexOf(newStep);
        List<String> newPrecedingStepIds = new ArrayList<>();
        for (int i = 0; i < newStepIdx; i++) {
            String precId = newSpec.steps().get(i).id();
            boolean existedInOld = oldSpec.steps().stream().anyMatch(s -> s.id().equals(precId));
            if (!existedInOld) {
                newPrecedingStepIds.add(precId);
            }
        }

        // If new preceding steps were added, check whether missing prerequisites require a restart
        if (!newPrecedingStepIds.isEmpty()) {
            boolean prerequisiteMissing = sessionContext.containsKey("require_all_prerequisites");
            if (prerequisiteMissing) {
                return new MigrationDecision(
                    DecisionType.RESTART_FROM_START,
                    newSpec.metadata().version(),
                    newSpec.steps().getFirst().id(),
                    "New prerequisite steps inserted before '" + currentStepId + "': " + newPrecedingStepIds + ". Restarting to execute prerequisites."
                );
            }
        }

        // Case D: Step contract compatible, new steps added after current step seamlessly chain
        return new MigrationDecision(
            DecisionType.CONTINUE_CURRENT_STEP,
            newSpec.metadata().version(),
            currentStepId,
            "Step '" + currentStepId + "' contract is compatible. Successfully transferred to version " + newSpec.metadata().version()
        );
    }
}
