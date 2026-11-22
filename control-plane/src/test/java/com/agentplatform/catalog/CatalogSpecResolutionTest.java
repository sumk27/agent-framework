package com.agentplatform.catalog;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.MetadataDef;
import com.agentplatform.spec.model.ModelClassDef;
import com.agentplatform.spec.model.StepDef;
import com.agentplatform.spec.model.ToolCollectionDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CatalogSpecResolutionTest {

    @Test
    @DisplayName("Upfront Load-Time Resolution: Merges catalog model baseline with agent-level one-off overrides")
    void testModelOverlayAndInheritResolution() throws Exception {
        ToolCatalogService catalogService = new ToolCatalogService();
        Path catalogDir = Path.of("../catalog");
        if (!java.nio.file.Files.exists(catalogDir)) {
            catalogDir = Path.of("catalog");
        }
        catalogService.loadFromDirectory(catalogDir);

        // Define an agent with modelClass referencing catalog baseline but overriding temperature & maxTokens
        ModelClassDef overlayDef = new ModelClassDef(
            null,
            null,
            0.65, // Agent-level one-off override
            null,
            8192, // Agent-level one-off override
            List.of(),
            null,
            null,
            "catalog:models/reasoning-heavy"
        );

        StepDef stepWithTemp = new StepDef(
            "step-1",
            "REASONING_HEAVY",
            "Solve dispute",
            List.of("calculate_vat"),
            30,
            null,
            null,
            0.0 // Step-level precision override
        );

        AgentSpec rawSpec = new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            new MetadataDef("test-overlay-agent", "1.0.0", null, "dev", "tester", "Test Agent", List.of()),
            null,
            null,
            null,
            Map.of("REASONING_HEAVY", overlayDef),
            List.of(stepWithTemp),
            null,
            null,
            new ToolCollectionDef(List.of(), List.of(), List.of(), List.of("calculate_vat")),
            null,
            null,
            null,
            null
        );

        // Perform Upfront Resolution at Load Time
        AgentSpec resolved = catalogService.resolveSpec(rawSpec, "fintech-tenant");

        // Verify Model Class Overlay Resolution
        ModelClassDef resolvedModel = resolved.modelClasses().get("REASONING_HEAVY");
        assertThat(resolvedModel).isNotNull();
        assertThat(resolvedModel.provider()).isEqualTo("anthropic");
        assertThat(resolvedModel.modelName()).isEqualTo("claude-3-7-sonnet");
        assertThat(resolvedModel.temperature()).isEqualTo(0.65); // Local override preserved
        assertThat(resolvedModel.maxTokens()).isEqualTo(8192);   // Local override preserved
        assertThat(resolvedModel.topP()).isEqualTo(1.0);         // Inherited from catalog baseline

        // Verify Tool Catalog Expansion
        assertThat(resolved.tools().local()).isNotEmpty();
        assertThat(resolved.tools().local().get(0).name()).isEqualTo("calculate_vat");
        assertThat(resolved.tools().local().get(0).entrypoint()).isEqualTo("tools/refund.py:calculate_vat");

        // Verify Step-level precision temperature
        assertThat(resolved.steps().get(0).temperature()).isEqualTo(0.0);
    }
}
