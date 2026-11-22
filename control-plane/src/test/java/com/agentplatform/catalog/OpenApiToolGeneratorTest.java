package com.agentplatform.catalog;

import com.agentplatform.spec.model.HttpToolDef;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiToolGeneratorTest {

    @Test
    @DisplayName("Generates declarative HttpToolDefs from OpenAPI YAML with canonical ARNs and approval gates")
    void testGenerateFromStripeOpenApiYaml() throws Exception {
        Path specPath = Path.of("../catalog/openapi/stripe-payment.yaml");
        if (!Files.exists(specPath)) {
            specPath = Path.of("catalog/openapi/stripe-payment.yaml");
        }
        String yamlContent = Files.readString(specPath);

        OpenApiToolGenerator generator = new OpenApiToolGenerator();
        OpenApiToolGenerator.OpenApiGenerationResult result = generator.generateFromSpec(
            yamlContent,
            "stripe-payment",
            null,
            "STRIPE_API_KEY",
            "fintech-tenant"
        );

        assertThat(result.apiName()).isEqualTo("stripe-payment");
        assertThat(result.version()).isEqualTo("1.0.0");
        assertThat(result.baseUrl()).isEqualTo("https://api.stripe.com");
        assertThat(result.tools()).hasSize(3);

        // 1. Verify GET charge (non-sensitive -> no approval required)
        OpenApiToolGenerator.GeneratedToolRecord getCharge = result.tools().stream()
            .filter(t -> t.toolDef().name().equals("get_charge"))
            .findFirst()
            .orElseThrow();

        assertThat(getCharge.httpMethod()).isEqualTo("GET");
        assertThat(getCharge.requiresApproval()).isFalse();
        assertThat(getCharge.arn()).isEqualTo("arn:agentplatform:fintech-tenant:tool:http/stripe-payment/get_charge:1.0.0");
        assertThat(getCharge.toolDef().url()).isEqualTo("https://api.stripe.com/v1/charges/{{charge_id}}");
        assertThat(getCharge.toolDef().headers()).containsEntry("Authorization", "Bearer {{STRIPE_API_KEY}}");

        Map<String, Object> getParams = getCharge.toolDef().parametersSchema();
        assertThat(getParams.get("type")).isEqualTo("object");
        Object getPropsObj = getParams.get("properties");
        assertThat(getPropsObj).isInstanceOf(Map.class);
        if (getPropsObj instanceof Map<?, ?> getProps) {
            assertThat(getProps.containsKey("charge_id")).isTrue();
        }

        // 2. Verify POST refund (sensitive keyword "refund" -> requires approval)
        OpenApiToolGenerator.GeneratedToolRecord createRefund = result.tools().stream()
            .filter(t -> t.toolDef().name().equals("create_refund"))
            .findFirst()
            .orElseThrow();

        assertThat(createRefund.httpMethod()).isEqualTo("POST");
        assertThat(createRefund.requiresApproval()).isTrue();
        assertThat(createRefund.arn()).isEqualTo("arn:agentplatform:fintech-tenant:tool:http/stripe-payment/create_refund:1.0.0");
        assertThat(createRefund.toolDef().url()).isEqualTo("https://api.stripe.com/v1/refunds");

        Map<String, Object> refundParams = createRefund.toolDef().parametersSchema();
        Object refundPropsObj = refundParams.get("properties");
        assertThat(refundPropsObj).isInstanceOf(Map.class);
        if (refundPropsObj instanceof Map<?, ?> refundProps) {
            assertThat(refundProps.containsKey("charge")).isTrue();
            assertThat(refundProps.containsKey("amount")).isTrue();
            assertThat(refundProps.containsKey("reason")).isTrue();
        }
        Object refundReqObj = refundParams.get("required");
        assertThat(refundReqObj).isInstanceOf(List.class);
        if (refundReqObj instanceof List<?> refundReq) {
            assertThat(refundReq.contains("charge")).isTrue();
            assertThat(refundReq.contains("amount")).isTrue();
        }

        // 3. Verify DELETE subscription (HTTP DELETE + "cancel" -> requires approval)
        OpenApiToolGenerator.GeneratedToolRecord cancelSub = result.tools().stream()
            .filter(t -> t.toolDef().name().equals("cancel_subscription"))
            .findFirst()
            .orElseThrow();

        assertThat(cancelSub.httpMethod()).isEqualTo("DELETE");
        assertThat(cancelSub.requiresApproval()).isTrue();
        assertThat(cancelSub.arn()).isEqualTo("arn:agentplatform:fintech-tenant:tool:http/stripe-payment/cancel_subscription:1.0.0");
    }

    @Test
    @DisplayName("Imports OpenAPI through ToolCatalogService and verifies multi-alias and ARN resolution")
    void testCatalogImportAndResolution() throws Exception {
        Path specPath = Path.of("../catalog/openapi/stripe-payment.yaml");
        if (!Files.exists(specPath)) {
            specPath = Path.of("catalog/openapi/stripe-payment.yaml");
        }
        String yamlContent = Files.readString(specPath);

        ToolCatalogService catalogService = new ToolCatalogService();
        catalogService.importOpenApi("default-tenant", "stripe", yamlContent, "https://mock.stripe.com", null);

        // 1. Resolve by primary alias
        Optional<HttpToolDef> byAlias = catalogService.resolveHttpTool("default-tenant", "stripe:create_refund");
        assertThat(byAlias).isPresent();
        assertThat(byAlias.get().url()).isEqualTo("https://mock.stripe.com/v1/refunds");
        assertThat(byAlias.get().requireApproval()).isTrue();

        // 2. Resolve by clean name
        Optional<HttpToolDef> byName = catalogService.resolveHttpTool("default-tenant", "create_refund");
        assertThat(byName).isPresent();

        // 3. Resolve by canonical ARN
        String expectedArn = "arn:agentplatform:default-tenant:tool:http/stripe/create_refund:1.0.0";
        Optional<HttpToolDef> byArn = catalogService.resolveHttpTool("default-tenant", expectedArn);
        assertThat(byArn).isPresent();
        assertThat(byArn.get().name()).isEqualTo("create_refund");
    }

    @Test
    @DisplayName("Parses Swagger 2.0 JSON specification with host and basePath synthesis")
    void testParseSwagger20Json() throws Exception {
        String swaggerJson = """
            {
              "swagger": "2.0",
              "info": {
                "title": "Inventory API",
                "version": "2.1.0"
              },
              "host": "api.inventory.example.com",
              "basePath": "/v2",
              "schemes": ["https"],
              "paths": {
                "/items/{sku}": {
                  "get": {
                    "operationId": "get_item_by_sku",
                    "summary": "Get item stock",
                    "parameters": [
                      {
                        "name": "sku",
                        "in": "path",
                        "required": true,
                        "type": "string"
                      }
                    ],
                    "responses": {
                      "200": { "description": "OK" }
                    }
                  }
                }
              }
            }
            """;

        OpenApiToolGenerator generator = new OpenApiToolGenerator();
        OpenApiToolGenerator.OpenApiGenerationResult result = generator.generateFromSpec(
            swaggerJson,
            "inventory-api",
            null,
            null,
            "retail-tenant"
        );

        assertThat(result.baseUrl()).isEqualTo("https://api.inventory.example.com/v2");
        assertThat(result.tools()).hasSize(1);

        OpenApiToolGenerator.GeneratedToolRecord itemTool = result.tools().get(0);
        assertThat(itemTool.toolDef().name()).isEqualTo("get_item_by_sku");
        assertThat(itemTool.toolDef().url()).isEqualTo("https://api.inventory.example.com/v2/items/{{sku}}");
        assertThat(itemTool.arn()).isEqualTo("arn:agentplatform:retail-tenant:tool:http/inventory-api/get_item_by_sku:2.1.0");
    }
}
