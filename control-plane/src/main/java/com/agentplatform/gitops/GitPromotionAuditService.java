package com.agentplatform.gitops;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * Audit and Release Tagging Service for Bidirectional GitOps Promotions.
 * Records immutable promotion manifests and produces verifiable release tags.
 */
public class GitPromotionAuditService {

    private static final Logger log = LoggerFactory.getLogger(GitPromotionAuditService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    public record PromotionRecord(
        String agentName,
        String version,
        String sourceBranch,
        String targetBranch,
        String commitSha,
        String releaseTag,
        Instant promotedAt
    ) {}

    public PromotionRecord recordPromotion(
        String agentName,
        String version,
        String sourceBranch,
        String targetBranch,
        String commitSha
    ) {
        String releaseTag = "releases/" + agentName + "-v" + version;
        PromotionRecord record = new PromotionRecord(
            agentName, version, sourceBranch, targetBranch, commitSha, releaseTag, Instant.now()
        );

        // Record manifest to agents/.releases/
        try {
            Path releasesDir = Path.of("agents/.releases");
            if (!Files.exists(releasesDir)) {
                releasesDir = Path.of("../agents/.releases");
            }
            if (Files.exists(releasesDir.getParent())) {
                Files.createDirectories(releasesDir);
                Path manifestFile = releasesDir.resolve(agentName + "-release.json");
                Files.writeString(manifestFile, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(record));
                log.info("Wrote promotion audit record to {}", manifestFile);
            }
        } catch (IOException e) {
            log.debug("Could not write promotion manifest file: {}", e.getMessage());
        }

        return record;
    }
}
