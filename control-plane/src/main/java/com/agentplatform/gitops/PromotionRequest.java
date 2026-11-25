package com.agentplatform.gitops;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Enterprise Four-Eyes (Maker-Checker) Promotion Request.
 * Captures the promotion proposal submitted by a developer/agent (Maker),
 * requiring explicit sign-off by a Code Owner or Platform Admin (Checker).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PromotionRequest(
    @JsonProperty("id") String id,
    @JsonProperty("tenantId") String tenantId,
    @JsonProperty("agentName") String agentName,
    @JsonProperty("candidateBranch") String candidateBranch,
    @JsonProperty("candidateVersion") String candidateVersion,
    @JsonProperty("targetEnvironment") String targetEnvironment,
    @JsonProperty("makerId") String makerId,
    @JsonProperty("makerGroups") List<String> makerGroups,
    @JsonProperty("requestedAt") Instant requestedAt,
    @JsonProperty("status") PromotionStatus status,
    @JsonProperty("checkerId") @Nullable String checkerId,
    @JsonProperty("checkerRole") @Nullable String checkerRole,
    @JsonProperty("checkerComment") @Nullable String checkerComment,
    @JsonProperty("reviewedAt") @Nullable Instant reviewedAt,
    @JsonProperty("specDiff") @Nullable String specDiff,
    @JsonProperty("verificationReport") @Nullable Map<String, Object> verificationReport
) {
    public PromotionRequest {
        makerGroups = makerGroups == null ? List.of() : List.copyOf(makerGroups);
        verificationReport = verificationReport == null ? null : Map.copyOf(verificationReport);
    }

    public enum PromotionStatus {
        PENDING_APPROVAL,
        APPROVED,
        REJECTED,
        CANCELLED
    }
}
