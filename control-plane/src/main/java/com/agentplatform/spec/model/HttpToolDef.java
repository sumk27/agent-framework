package com.agentplatform.spec.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * Declarative configuration-based HTTP/REST API tool definition.
 * Enables agents to execute external REST API operations purely via YAML configuration
 * without requiring bespoke Python wrapper code.
 */
public record HttpToolDef(
    @NotBlank
    String name,

    @NotBlank
    String description,

    @JsonProperty("method")
    String method, // GET, POST, PUT, DELETE, PATCH

    @NotBlank
    @JsonProperty("url")
    String url, // e.g. "https://api.internal/orders/{{orderId}}"

    @JsonProperty("headers")
    @Nullable Map<String, String> headers,

    @JsonProperty("queryParams")
    @Nullable Map<String, String> queryParams,

    @JsonProperty("bodyTemplate")
    @Nullable String bodyTemplate,

    @JsonProperty("parametersSchema")
    @Nullable Map<String, Object> parametersSchema,

    @JsonProperty("authCredentialKeyRef")
    @Nullable String authCredentialKeyRef,

    @JsonProperty("timeoutSeconds")
    int timeoutSeconds,

    @JsonProperty("requireApproval")
    boolean requireApproval,

    @JsonProperty("approvalSchema")
    @Nullable Map<String, Object> approvalSchema
) {
    public HttpToolDef(
        String name,
        String description,
        String method,
        String url,
        @Nullable Map<String, String> headers,
        @Nullable Map<String, String> queryParams,
        @Nullable String bodyTemplate,
        @Nullable Map<String, Object> parametersSchema,
        @Nullable String authCredentialKeyRef,
        int timeoutSeconds,
        boolean requireApproval
    ) {
        this(name, description, method, url, headers, queryParams, bodyTemplate, parametersSchema, authCredentialKeyRef, timeoutSeconds, requireApproval, null);
    }

    public HttpToolDef {
        method = (method == null || method.isBlank()) ? "GET" : method.toUpperCase();
        timeoutSeconds = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        queryParams = queryParams == null ? Map.of() : Map.copyOf(queryParams);
        parametersSchema = parametersSchema == null ? Map.of() : Map.copyOf(parametersSchema);
        approvalSchema = approvalSchema == null ? null : Map.copyOf(approvalSchema);
    }
}
