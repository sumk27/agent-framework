package com.agentplatform.mcp.sdk;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.HttpToolDef;
import com.agentplatform.spec.model.LocalToolDef;
import com.agentplatform.spec.model.MCPDef;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Generates compact, typed Python SDK signatures and docstrings for Code Mode.
 * Transforms extensive JSON schemas into minimal Python stubs for progressive disclosure,
 * reducing system prompt token overhead by up to 98%.
 */
public class McpSdkGenerator {

    /**
     * Generates Python SDK type stubs for all tools declared in an AgentSpec.
     */
    public String generateSdkHeader(AgentSpec spec) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ====================================================================\n");
        sb.append("# CODE MODE ACTIVE: Programmatic Python Tool Orchestration\n");
        sb.append("# Write valid Python code using `mcp.<service>.<tool>(**kwargs)`.\n");
        sb.append("# NOTE: Do NOT `import <service>`. All services and tools are pre-bound onto `mcp`.\n");
        sb.append("# Use loops, list comprehensions, and data transformations locally.\n");
        sb.append("# Intermediate data stays in worker memory; only print() final outputs.\n");
        sb.append("# ====================================================================\n\n");

        if (spec.tools() != null) {
            // 1. MCP Tools
            List<MCPDef> mcps = spec.tools().mcp();
            if (mcps != null && !mcps.isEmpty()) {
                sb.append("# --- Connected MCP Services ---\n");
                for (MCPDef mcp : mcps) {
                    String sName = sanitizeServiceName(mcp.name());
                    sb.append(String.format("# mcp.%s (Transport: %s)\n", sName, mcp.transport()));
                    if (mcp.scope() != null && !mcp.scope().isBlank()) {
                        sb.append(String.format("#   Scope: %s\n", mcp.scope()));
                    }
                }
                sb.append("\n");
            }

            // 2. Local Python Tools
            List<LocalToolDef> localTools = spec.tools().local();
            if (localTools != null && !localTools.isEmpty()) {
                sb.append("# --- Local Agent Tools ---\n");
                for (LocalToolDef lt : localTools) {
                    sb.append(String.format("# mcp.local.%s(%s)\n", sanitizeFunctionName(lt.name()), formatParams(lt.parametersSchema())));
                    sb.append(String.format("#     %s\n", lt.description()));
                }
                sb.append("\n");
            }

            // 3. Declarative HTTP Tools
            List<HttpToolDef> httpTools = spec.tools().http();
            if (httpTools != null && !httpTools.isEmpty()) {
                sb.append("# --- HTTP API Tools ---\n");
                for (HttpToolDef ht : httpTools) {
                    sb.append(String.format("# mcp.http.%s(%s)\n", sanitizeFunctionName(ht.name()), formatParams(ht.parametersSchema())));
                    sb.append(String.format("#     [%s] %s\n", ht.method(), ht.description()));
                }
                sb.append("\n");
            }
        }

        if (spec.memory() != null && spec.memory().enabled()) {
            sb.append("# --- Memory Context ---\n");
            sb.append("# memory.private: dict                 # Private agent memory across runs\n");
            sb.append("# memory.shared[key]: dict             # Mounted shared memory blackboards (RBAC validated)\n");
            if (!spec.memory().claims().isEmpty()) {
                sb.append("# Claimed shared keys: ");
                sb.append(spec.memory().claims().stream().map(c -> c.key() + (c.isReadOnly() ? " (READ_ONLY)" : " (READ_WRITE)")).toList());
                sb.append("\n");
            }
            sb.append("# context.interval.start / .end        # Airflow-style execution time interval\n\n");
        }

        sb.append("# --- Built-in Helpers ---\n");
        sb.append("# mcp.search(query: str) -> list[dict]  # Discovers catalog tools\n");
        sb.append("# session: dict                         # Persists state across conversational turns\n");

        return sb.toString();
    }

    private String sanitizeServiceName(String name) {
        return name.toLowerCase().replace("-", "_").replaceAll("[^a-z0-9_]", "");
    }

    private String sanitizeFunctionName(String name) {
        return name.toLowerCase().replace("-", "_").replaceAll("[^a-z0-9_]", "");
    }

    private String formatParams(@Nullable Map<String, Object> schema) {
        if (schema == null || schema.isEmpty()) {
            return "**kwargs";
        }
        Object propsObj = schema.get("properties");
        if (propsObj instanceof Map<?, ?> props && !props.isEmpty()) {
            List<String> params = props.keySet().stream()
                .map(k -> String.valueOf(k).replace("-", "_"))
                .toList();
            return String.join(", ", params);
        }
        return "**kwargs";
    }
}
