package com.agentplatform.catalog;

import com.agentplatform.security.resource.ResourceArn;
import com.agentplatform.spec.model.HttpToolDef;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.MCPDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ToolCatalogServiceTest {

    @Test
    @DisplayName("Registers and resolves local tool across aliases and canonical ARN")
    void testRegisterAndResolveLocalTool() {
        ToolCatalogService service = new ToolCatalogService();
        LocalToolDef vatTool = new LocalToolDef(
            "calculate_vat",
            "tools/refund.py:calculate_vat",
            null,
            "Calculates European VAT",
            Map.of("amount", Map.of("type", "number")),
            false,
            30,
            "tools/refund.py:health_check"
        );

        service.registerLocalTool("fintech-tenant", vatTool, "1.2.0");

        // 1. Resolve by direct name
        Optional<LocalToolDef> byName = service.resolveLocalTool("fintech-tenant", "calculate_vat");
        assertThat(byName).isPresent();
        assertThat(byName.get().name()).isEqualTo("calculate_vat");

        // 2. Resolve by prefixed ref
        Optional<LocalToolDef> byRef = service.resolveLocalTool("fintech-tenant", "catalog:calculate_vat");
        assertThat(byRef).isPresent();

        // 3. Resolve by canonical ARN
        String toolArn = ResourceArn.forTool("fintech-tenant", "calculate_vat", "1.2.0").toArnString();
        Optional<LocalToolDef> byArn = service.resolveLocalTool("fintech-tenant", toolArn);
        assertThat(byArn).isPresent();
        assertThat(byArn.get().description()).isEqualTo("Calculates European VAT");
    }

    @Test
    @DisplayName("Registers and resolves MCP across aliases and canonical ARN")
    void testRegisterAndResolveMcp() {
        ToolCatalogService service = new ToolCatalogService();
        MCPDef zendesk = new MCPDef(
            "zendesk-mcp",
            "group",
            "sse",
            null,
            "https://mcp.zendesk.internal/rpc",
            Map.of(),
            List.of("tickets:read"),
            true,
            "/health",
            true
        );

        service.registerMcp("support-tenant", zendesk, "2.0.0");

        // 1. Direct name
        Optional<MCPDef> byName = service.resolveMcp("support-tenant", "zendesk-mcp");
        assertThat(byName).isPresent();

        // 2. Prefixed ref
        Optional<MCPDef> byRef = service.resolveMcp("support-tenant", "mcp:zendesk-mcp");
        assertThat(byRef).isPresent();

        // 3. Canonical ARN
        String mcpArn = ResourceArn.forMcp("support-tenant", "zendesk-mcp").toArnString();
        Optional<MCPDef> byArn = service.resolveMcp("support-tenant", mcpArn);
        assertThat(byArn).isPresent();
        assertThat(byArn.get().url()).isEqualTo("https://mcp.zendesk.internal/rpc");
    }

    @Test
    @DisplayName("Loads and discovers catalog tool files from directory")
    void testLoadFromCatalogDirectory() throws Exception {
        ToolCatalogService service = new ToolCatalogService();
        Path catalogDir = Path.of("../catalog");
        if (!java.nio.file.Files.exists(catalogDir)) {
            catalogDir = Path.of("catalog");
        }

        service.loadFromDirectory(catalogDir);

        Optional<LocalToolDef> vat = service.resolveLocalTool("default-tenant", "calculate_vat");
        assertThat(vat).isPresent();
        assertThat(vat.get().entrypoint()).isEqualTo("tools/refund.py:calculate_vat");

        Optional<MCPDef> zendesk = service.resolveMcp("default-tenant", "zendesk-mcp");
        assertThat(zendesk).isPresent();
        assertThat(zendesk.get().transport()).isEqualTo("sse");
    }

    @Test
    @DisplayName("Automatically registers built-in virtualized tools like read_scratch")
    void testBuiltInToolsRegistration() {
        ToolCatalogService service = new ToolCatalogService();
        Optional<LocalToolDef> readScratch = service.resolveLocalTool("default-tenant", "read_scratch");
        assertThat(readScratch).isPresent();
        assertThat(readScratch.get().description()).contains("ephemeral scratch storage");
        assertThat(readScratch.get().parametersSchema()).containsKey("scratch_ref");
    }
}
