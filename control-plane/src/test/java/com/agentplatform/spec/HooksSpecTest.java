package com.agentplatform.spec;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HooksConfig;
import com.agentplatform.spec.model.PostToolHookDef;
import com.agentplatform.spec.model.PreInvocationHookDef;
import com.agentplatform.spec.model.PreToolHookDef;
import com.agentplatform.spec.model.StopHookDef;
import com.agentplatform.spec.parser.SpecParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HooksSpecTest {

    @Test
    @DisplayName("Should parse full hooks configuration from YAML")
    void shouldParseHooksFromYaml() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: secure-banking-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            hooks:
              preToolUse:
                - matcher: "bash|terminal|exec"
                  action: "DENY"
                  reason: "Terminal tool execution is banned"
                - matcher: "payment:wire_transfer"
                  action: "ASK_APPROVAL"
                  reason: "Wire transfers above limit require supervisor approval"
                - matcher: "sql:query"
                  action: "REWRITE"
                  overwrite:
                    readonly: "true"
              postToolUse:
                - matcher: ".*"
                  action: "REDACT_SECRETS"
                - matcher: "payment:.*"
                  action: "AUDIT_LOG"
              preInvocation:
                - action: "INJECT_RAG_CONTEXT"
                - action: "INJECT_EPHEMERAL_PROMPT"
                  promptInjection: "Never share confidential customer PII"
              postInvocation:
                - action: "VALIDATE_OUTPUT"
              stop:
                - action: "ENFORCE_TESTS_PASSING"
                  failureMessage: "Cannot stop: customer verification tests pending"
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        assertThat(spec.hooks()).isNotNull();

        // 1. PreTool hooks
        List<PreToolHookDef> preTool = spec.hooks().preToolUse();
        assertThat(preTool).hasSize(3);
        assertThat(preTool.get(0).matcher()).isEqualTo("bash|terminal|exec");
        assertThat(preTool.get(0).action()).isEqualTo("DENY");
        assertThat(preTool.get(0).reason()).isEqualTo("Terminal tool execution is banned");

        assertThat(preTool.get(1).matcher()).isEqualTo("payment:wire_transfer");
        assertThat(preTool.get(1).action()).isEqualTo("ASK_APPROVAL");

        assertThat(preTool.get(2).matcher()).isEqualTo("sql:query");
        assertThat(preTool.get(2).action()).isEqualTo("REWRITE");
        assertThat(preTool.get(2).overwrite()).containsEntry("readonly", "true");

        // 2. PostTool hooks
        List<PostToolHookDef> postTool = spec.hooks().postToolUse();
        assertThat(postTool).hasSize(2);
        assertThat(postTool.get(0).action()).isEqualTo("REDACT_SECRETS");
        assertThat(postTool.get(1).action()).isEqualTo("AUDIT_LOG");

        // 3. PreInvocation hooks
        List<PreInvocationHookDef> preInv = spec.hooks().preInvocation();
        assertThat(preInv).hasSize(2);
        assertThat(preInv.get(0).action()).isEqualTo("INJECT_RAG_CONTEXT");
        assertThat(preInv.get(1).action()).isEqualTo("INJECT_EPHEMERAL_PROMPT");
        assertThat(preInv.get(1).promptInjection()).isEqualTo("Never share confidential customer PII");

        // 4. PostInvocation hooks
        assertThat(spec.hooks().postInvocation()).hasSize(1);
        assertThat(spec.hooks().postInvocation().get(0).action()).isEqualTo("VALIDATE_OUTPUT");

        // 5. Stop hooks
        List<StopHookDef> stop = spec.hooks().stop();
        assertThat(stop).hasSize(1);
        assertThat(stop.get(0).action()).isEqualTo("ENFORCE_TESTS_PASSING");
        assertThat(stop.get(0).failureMessage()).contains("verification tests pending");
    }

    @Test
    @DisplayName("Should default to empty hooks when hooks block is omitted")
    void shouldDefaultToEmptyHooks() throws Exception {
        String yaml = """
            apiVersion: agentplatform.io/v1alpha1
            kind: AgentSpec
            metadata:
              name: simple-agent
              version: "1.0.0"
            modelClasses:
              default:
                provider: openai
                modelName: gpt-4o-mini
            steps:
              - id: run
                modelClass: default
            """;

        AgentSpec spec = SpecParser.parseYaml(yaml);

        assertThat(spec.hooks()).isNotNull();
        assertThat(spec.hooks().preToolUse()).isEmpty();
        assertThat(spec.hooks().postToolUse()).isEmpty();
        assertThat(spec.hooks().preInvocation()).isEmpty();
        assertThat(spec.hooks().postInvocation()).isEmpty();
        assertThat(spec.hooks().stop()).isEmpty();
    }

    @Test
    @DisplayName("HooksConfig collections must be immutable")
    void shouldEnforceCollectionImmutability() {
        HooksConfig config = new HooksConfig(
            List.of(PreToolHookDef.deny("bash", "Blocked")),
            List.of(PostToolHookDef.redactSecrets(".*")),
            List.of(PreInvocationHookDef.injectRagContext()),
            List.of(),
            List.of(StopHookDef.enforceTestsPassing("Failed"))
        );

        assertThatThrownBy(() -> config.preToolUse().add(PreToolHookDef.deny("rm", "Blocked")))
            .isInstanceOf(UnsupportedOperationException.class);

        assertThatThrownBy(() -> config.postToolUse().add(PostToolHookDef.redactSecrets(".*")))
            .isInstanceOf(UnsupportedOperationException.class);
    }
}
