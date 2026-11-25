package com.agentplatform.notification;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Universal Event payload for Enterprise Notifications.
 */
public record NotificationEvent(
    String id,
    String tenantId,
    String eventType,
    String agentName,
    @Nullable String branch,
    @Nullable String version,
    String title,
    String summary,
    @Nullable String actorId,
    @Nullable String ownerGroup,
    @Nullable String deepLink,
    Map<String, Object> details,
    Instant timestamp
) {
    public NotificationEvent {
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    public static NotificationEvent promotionRequested(
            String tenantId,
            String agentName,
            String branch,
            String version,
            String makerId,
            @Nullable String ownerGroup,
            String requestId,
            String deepLink,
            Map<String, Object> details) {
        return new NotificationEvent(
                "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                tenantId,
                "PROMOTION_REQUESTED",
                agentName,
                branch,
                version,
                "🚀 Promotion Sign-Off Required: " + agentName,
                "Maker '" + makerId + "' requested promotion of candidate branch '" + branch + "' (v" + version + ") to Production. Awaiting sign-off by Code Owner or Admin.",
                makerId,
                ownerGroup,
                deepLink,
                details,
                Instant.now()
        );
    }

    public static NotificationEvent promotionApproved(
            String tenantId,
            String agentName,
            String branch,
            String version,
            String checkerId,
            String checkerRole,
            @Nullable String ownerGroup,
            String deepLink) {
        return new NotificationEvent(
                "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                tenantId,
                "PROMOTION_APPROVED",
                agentName,
                branch,
                version,
                "✅ Promotion Approved: " + agentName,
                "Checker '" + checkerId + "' (" + checkerRole + ") approved promotion of '" + agentName + "' (v" + version + ") to Production.",
                checkerId,
                ownerGroup,
                deepLink,
                Map.of("checkerRole", checkerRole),
                Instant.now()
        );
    }

    public static NotificationEvent promotionRejected(
            String tenantId,
            String agentName,
            String branch,
            String version,
            String checkerId,
            String reason,
            @Nullable String ownerGroup,
            String deepLink) {
        return new NotificationEvent(
                "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                tenantId,
                "PROMOTION_REJECTED",
                agentName,
                branch,
                version,
                "❌ Promotion Rejected: " + agentName,
                "Checker '" + checkerId + "' rejected promotion of '" + agentName + "'. Reason: " + reason,
                checkerId,
                ownerGroup,
                deepLink,
                Map.of("reason", reason),
                Instant.now()
        );
    }

    public static NotificationEvent hitlApprovalRequired(
            String tenantId,
            String agentName,
            String toolName,
            String runId,
            String actorId,
            @Nullable String ownerGroup,
            String deepLink,
            Map<String, Object> toolArguments) {
        return new NotificationEvent(
                "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                tenantId,
                "HITL_APPROVAL_REQUIRED",
                agentName,
                null,
                null,
                "⚠️ Human Authorization Required: " + agentName + " -> " + toolName,
                "Tool '" + toolName + "' was intercepted by policy and paused execution awaiting human authorization.",
                actorId,
                ownerGroup,
                deepLink,
                Map.of("runId", runId, "toolName", toolName, "arguments", toolArguments),
                Instant.now()
        );
    }
}
