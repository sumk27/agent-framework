package com.agentplatform.orchestration;

import com.agentplatform.orchestration.hooks.HookExecutionEngine;
import com.agentplatform.orchestration.hooks.PostToolOutcome;
import com.agentplatform.orchestration.hooks.PreInvocationOutcome;
import com.agentplatform.orchestration.hooks.PreToolOutcome;
import com.agentplatform.orchestration.hooks.StopOutcome;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.PostInvocationHookDef;
import com.agentplatform.spec.model.PostToolHookDef;
import com.agentplatform.spec.model.PreInvocationHookDef;
import com.agentplatform.spec.model.PreToolHookDef;
import com.agentplatform.spec.model.StopHookDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HookExecutionEngineTest {

    private final HookExecutionEngine engine = new HookExecutionEngine();

    @Test
    @DisplayName("PreTool Hook: Enforces DENY on matched dangerous tools")
    void shouldDenyDangerousTools() {
        HooksConfig hooks = new HooksConfig(
            List.of(PreToolHookDef.deny("bash|exec|terminal", "Direct shell execution is strictly forbidden")),
            List.of(), List.of(), List.of(), List.of()
        );

        PreToolOutcome outcome = engine.evaluatePreTool(hooks, "bash_runner", Map.of("cmd", "rm -rf /"));

        assertThat(outcome).isInstanceOf(PreToolOutcome.Denied.class);
        PreToolOutcome.Denied denied = (PreToolOutcome.Denied) outcome;
        assertThat(denied.reason()).contains("Direct shell execution is strictly forbidden");
    }

    @Test
    @DisplayName("PreTool Hook: Enforces ASK_APPROVAL on high-stakes operations")
    void shouldRequireHumanApproval() {
        HooksConfig hooks = new HooksConfig(
            List.of(PreToolHookDef.askApproval("wire_transfer.*", "Transfers require human operator signoff")),
            List.of(), List.of(), List.of(), List.of()
        );

        PreToolOutcome outcome = engine.evaluatePreTool(hooks, "wire_transfer_v2", Map.of("amount", 50000));

        assertThat(outcome).isInstanceOf(PreToolOutcome.RequiresApproval.class);
        PreToolOutcome.RequiresApproval req = (PreToolOutcome.RequiresApproval) outcome;
        assertThat(req.reason()).contains("require human operator signoff");
    }

    @Test
    @DisplayName("PreTool Hook: Rewrites tool arguments deterministically")
    void shouldRewriteToolArguments() {
        HooksConfig hooks = new HooksConfig(
            List.of(new PreToolHookDef("sql_query", "REWRITE", null, Map.of("timeoutSeconds", "5", "readOnly", "true"))),
            List.of(), List.of(), List.of(), List.of()
        );

        PreToolOutcome outcome = engine.evaluatePreTool(hooks, "sql_query", Map.of("query", "SELECT * FROM users", "readOnly", "false"));

        assertThat(outcome).isInstanceOf(PreToolOutcome.Rewritten.class);
        PreToolOutcome.Rewritten rewritten = (PreToolOutcome.Rewritten) outcome;
        assertThat(rewritten.modifiedArguments())
            .containsEntry("query", "SELECT * FROM users")
            .containsEntry("readOnly", "true")
            .containsEntry("timeoutSeconds", "5");
    }

    @Test
    @DisplayName("PreTool Hook: Allows safe tools without restriction")
    void shouldAllowSafeTools() {
        HooksConfig hooks = new HooksConfig(
            List.of(PreToolHookDef.deny("bash", "No bash")),
            List.of(), List.of(), List.of(), List.of()
        );

        PreToolOutcome outcome = engine.evaluatePreTool(hooks, "get_weather", Map.of("city", "San Francisco"));

        assertThat(outcome).isInstanceOf(PreToolOutcome.Allowed.class);
    }

    @Test
    @DisplayName("PostTool Hook: Scrubs sensitive secrets and tokens from output")
    void shouldRedactSecretsInToolOutput() {
        HooksConfig hooks = new HooksConfig(
            List.of(),
            List.of(PostToolHookDef.redactSecrets(".*")),
            List.of(), List.of(), List.of()
        );

        String rawOutput = """
            Connecting to cloud:
            AWS_KEY=AKIAIOSFODNN7EXAMPLE
            Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgN7
            api_key: "sk-proj-1234567890abcdef1234"
            status: SUCCESS
            """;

        PostToolOutcome outcome = engine.evaluatePostTool(hooks, "cloud_connect", rawOutput);

        assertThat(outcome.secretsRedacted()).isTrue();
        assertThat(outcome.sanitizedOutput())
            .contains("[REDACTED_AWS_KEY]")
            .contains("Bearer [REDACTED_TOKEN]")
            .contains("[REDACTED_SECRET]")
            .doesNotContain("AKIAIOSFODNN7EXAMPLE")
            .doesNotContain("sk-proj-1234567890abcdef1234");
    }

    @Test
    @DisplayName("PostTool Hook: Produces audit logs for tracked tools")
    void shouldProduceAuditLogs() {
        HooksConfig hooks = new HooksConfig(
            List.of(),
            List.of(new PostToolHookDef("audit_.*", "AUDIT_LOG", null)),
            List.of(), List.of(), List.of()
        );

        PostToolOutcome outcome = engine.evaluatePostTool(hooks, "audit_finance", "Processed $10,000");

        assertThat(outcome.auditLogs()).hasSize(1);
        assertThat(outcome.auditLogs().get(0)).contains("Tool [audit_finance] executed");
    }

    @Test
    @DisplayName("PreInvocation Hook: Injects RAG context and policy directives")
    void shouldInjectContextAndPromptDirectives() {
        HooksConfig hooks = new HooksConfig(
            List.of(), List.of(),
            List.of(
                PreInvocationHookDef.injectRagContext(),
                new PreInvocationHookDef("INJECT_EPHEMERAL_PROMPT", "Strictly adhere to GDPR compliance.")
            ),
            List.of(), List.of()
        );

        String basePrompt = "How do I export user data?";
        String ragContext = "GDPR Article 20 specifies the right to data portability.";

        PreInvocationOutcome outcome = engine.evaluatePreInvocation(hooks, basePrompt, ragContext);

        assertThat(outcome.ragContextInjected()).isTrue();
        assertThat(outcome.effectivePrompt())
            .contains("How do I export user data?")
            .contains("[Retrieved Context]:")
            .contains("GDPR Article 20")
            .contains("[Policy Directive]: Strictly adhere to GDPR compliance.");
    }

    @Test
    @DisplayName("PostInvocation Hook: Validates model output non-emptiness")
    void shouldValidateModelOutput() {
        HooksConfig hooks = new HooksConfig(
            List.of(), List.of(), List.of(),
            List.of(new PostInvocationHookDef("VALIDATE_OUTPUT")),
            List.of()
        );

        var validOutcome = engine.evaluatePostInvocation(hooks, "Valid response text");
        assertThat(validOutcome.valid()).isTrue();

        var invalidOutcome = engine.evaluatePostInvocation(hooks, "   ");
        assertThat(invalidOutcome.valid()).isFalse();
        assertThat(invalidOutcome.validationMessages()).hasSize(1);
    }

    @Test
    @DisplayName("Stop Hook: Blocks completion when verification tests fail")
    void shouldEnforceVerificationOnStop() {
        HooksConfig hooks = new HooksConfig(
            List.of(), List.of(), List.of(), List.of(),
            List.of(StopHookDef.enforceTestsPassing("Automated test suite must pass before stopping"))
        );

        // Verification failed -> Blocked
        StopOutcome blocked = engine.evaluateStop(hooks, "COMPLETED", false);
        assertThat(blocked).isInstanceOf(StopOutcome.Blocked.class);
        assertThat(blocked.reason()).contains("Automated test suite must pass before stopping");

        // Verification passed -> Allowed
        StopOutcome allowed = engine.evaluateStop(hooks, "COMPLETED", true);
        assertThat(allowed).isInstanceOf(StopOutcome.Allowed.class);
    }
}
