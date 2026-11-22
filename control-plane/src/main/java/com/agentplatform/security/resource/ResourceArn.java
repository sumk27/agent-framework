package com.agentplatform.security.resource;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Universal Resource Name (ARN) for the Agent Platform.
 * Canonical structure:
 * <pre>
 * arn:agentplatform:&lt;tenantId&gt;:&lt;service&gt;:&lt;resourceType&gt;/&lt;resourcePath&gt;
 * </pre>
 * Examples:
 * <ul>
 *   <li>{@code arn:agentplatform:acme:mcp:def/stripe}</li>
 *   <li>{@code arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod}</li>
 *   <li>{@code arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/issue_refund}</li>
 *   <li>{@code arn:agentplatform:acme:vectordb:database/qdrant-prod/finance_kb/collection/invoices}</li>
 *   <li>{@code arn:agentplatform:acme:agent:dept/support/customer-support-agent/step/triage}</li>
 * </ul>
 */
public record ResourceArn(
    String partition,
    String tenantId,
    String service,
    String resourceType,
    String resourcePath
) {
    public static final String DEFAULT_PARTITION = "agentplatform";

    public ResourceArn {
        Objects.requireNonNull(partition, "partition must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(service, "service must not be null");
        Objects.requireNonNull(resourceType, "resourceType must not be null");
        Objects.requireNonNull(resourcePath, "resourcePath must not be null");
    }

    public static ResourceArn of(String tenantId, String service, String resourceType, String resourcePath) {
        return new ResourceArn(DEFAULT_PARTITION, tenantId, service, resourceType, resourcePath.replaceAll("^/+", ""));
    }

    public static ResourceArn forAgent(String tenantId, String env, String agentName, String version) {
        return new ResourceArn(DEFAULT_PARTITION, tenantId, "agent", "def", env + "/" + agentName + ":" + version);
    }

    public static ResourceArn forTool(String tenantId, String toolName, String version) {
        return new ResourceArn(DEFAULT_PARTITION, tenantId, "tool", "def", toolName + ":" + version);
    }

    public static ResourceArn forMcp(String tenantId, String mcpName) {
        return new ResourceArn(DEFAULT_PARTITION, tenantId, "mcp", "instance", mcpName);
    }

    public static ResourceArn forRun(String tenantId, String agentName, String runId) {
        return new ResourceArn(DEFAULT_PARTITION, tenantId, "runtime", "run", agentName + "/" + runId);
    }

    /**
     * Parses a canonical ARN string into a structured ResourceArn.
     */
    public static ResourceArn parse(String arn) {
        Objects.requireNonNull(arn, "ARN must not be null");
        String[] parts = arn.split(":", 5);
        if (parts.length != 5 || !"arn".equalsIgnoreCase(parts[0])) {
            throw new IllegalArgumentException("Invalid ARN format. Expected 'arn:<partition>:<tenant>:<service>:<type>/<path>', got: " + arn);
        }

        String partition = parts[1];
        String tenantId = parts[2];
        String service = parts[3];
        String remainder = parts[4];

        int slashIdx = remainder.indexOf('/');
        if (slashIdx == -1) {
            throw new IllegalArgumentException("Invalid ARN format: missing resource path slash in: " + arn);
        }

        String type = remainder.substring(0, slashIdx);
        String path = remainder.substring(slashIdx + 1);

        return new ResourceArn(partition, tenantId, service, type, path);
    }

    /**
     * Formats this record into its canonical ARN string.
     */
    public String toArnString() {
        return "arn:" + partition + ":" + tenantId + ":" + service + ":" + resourceType + "/" + resourcePath;
    }

    @Override
    public String toString() {
        return toArnString();
    }

    /**
     * Deterministically derives the parent ARN in O(1) memory without database lookup.
     * For example:
     * arn:...:mcp:instance/ecomm/prod/stripe/tool/refund -> arn:...:mcp:instance/ecomm/prod/stripe
     * Returns null if at root level.
     */
    public @Nullable ResourceArn parentArn() {
        int lastSlash = resourcePath.lastIndexOf('/');
        if (lastSlash <= 0) {
            return null;
        }

        // Check if there is an intermediate container keyword like /tool/, /collection/, /step/, /branch/
        String sub = resourcePath.substring(0, lastSlash);
        int subSlash = sub.lastIndexOf('/');
        if (subSlash > 0) {
            String segment = sub.substring(subSlash + 1);
            if (segment.equals("tool") || segment.equals("collection") || segment.equals("step") || segment.equals("branch") || segment.equals("approval")) {
                // Return parent up to the container keyword's parent
                return new ResourceArn(partition, tenantId, service, resourceType, sub.substring(0, subSlash));
            }
        }
        return new ResourceArn(partition, tenantId, service, resourceType, sub);
    }

    /**
     * Checks if this ARN matches a wildcard ARN pattern (supports '*' and '**').
     */
    public boolean matches(String arnPattern) {
        if (arnPattern.equals("*") || arnPattern.equals(toArnString())) {
            return true;
        }
        StringBuilder sb = new StringBuilder("^");
        int i = 0;
        int len = arnPattern.length();
        while (i < len) {
            char c = arnPattern.charAt(i);
            if (c == '*') {
                if (i + 1 < len && arnPattern.charAt(i + 1) == '*') {
                    sb.append(".*");
                    i += 2;
                } else {
                    sb.append("[^:]*");
                    i++;
                }
            } else if ("\\.[]{}()+-^$|?".indexOf(c) != -1) {
                sb.append('\\').append(c);
                i++;
            } else {
                sb.append(c);
                i++;
            }
        }
        sb.append("$");
        return Pattern.compile(sb.toString()).matcher(toArnString()).matches();
    }
}
