package com.agentplatform.gitops;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Multi-Tenant, Multi-Repository GitOps Synchronization Service.
 * Validates cryptographic webhook HMAC signatures, executes automated SAST analysis,
 * enforces tenant boundaries, and coordinates First-to-Prod promotion locks.
 */
public class MultiTenantGitOpsService {

    private static final Logger log = LoggerFactory.getLogger(MultiTenantGitOpsService.class);

    public record GitOpsWebhookResult(
        boolean success,
        String tenantId,
        String repoId,
        String commitSha,
        String branch,
        List<String> processedAgents,
        List<String> errors,
        String message
    ) {}

    private final TenantGitRepoRegistry repoRegistry;
    private final GitOpsSyncService gitOpsSyncService;
    private final AgentRepository agentRepository;
    private final AgentSASTAnalyzer sastAnalyzer;

    public MultiTenantGitOpsService(
        TenantGitRepoRegistry repoRegistry,
        GitOpsSyncService gitOpsSyncService,
        AgentRepository agentRepository,
        AgentSASTAnalyzer sastAnalyzer
    ) {
        this.repoRegistry = repoRegistry;
        this.gitOpsSyncService = gitOpsSyncService;
        this.agentRepository = agentRepository;
        this.sastAnalyzer = sastAnalyzer;
    }

    /**
     * Verifies GitHub/GitLab HMAC-SHA256 signature in constant time to prevent timing attacks.
     */
    public boolean verifyWebhookSignature(String payload, String secret, String signatureHeader) {
        if (signatureHeader == null || secret == null || secret.isBlank()) {
            return false;
        }

        try {
            String cleanHeader = signatureHeader.trim();
            if (cleanHeader.startsWith("sha256=")) {
                cleanHeader = cleanHeader.substring("sha256=".length());
            }

            Mac hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            hmac.init(secretKey);
            byte[] hash = hmac.doFinal(payload.getBytes(StandardCharsets.UTF_8));

            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }

            return MessageDigest.isEqual(
                hex.toString().getBytes(StandardCharsets.UTF_8),
                cleanHeader.getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            log.warn("HMAC signature verification failed: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Processes a multi-tenant Git repository webhook event with spec files.
     */
    public GitOpsWebhookResult processWebhook(
        String tenantId,
        String repoId,
        String branch,
        String commitSha,
        Map<String, String> changedSpecYamlFiles,
        String signatureHeader,
        String rawPayload
    ) {
        Optional<TenantGitRepoConfig> repoOpt = repoRegistry.getRepo(tenantId, repoId);
        if (repoOpt.isEmpty()) {
            return new GitOpsWebhookResult(
                false, tenantId, repoId, commitSha, branch, List.of(),
                List.of("Tenant repository not registered"), "Tenant repository configuration not found"
            );
        }

        TenantGitRepoConfig repoConfig = repoOpt.get();

        // 1. Verify Webhook Signature if secret configured
        if (repoConfig.webhookSecret() != null && !repoConfig.webhookSecret().isBlank()) {
            boolean validSignature = verifyWebhookSignature(rawPayload, repoConfig.webhookSecret(), signatureHeader);
            if (!validSignature) {
                log.warn("Unauthorized webhook attempt for tenant={}, repo={}", tenantId, repoId);
                return new GitOpsWebhookResult(
                    false, tenantId, repoId, commitSha, branch, List.of(),
                    List.of("Invalid HMAC-SHA256 signature"), "Signature verification failed"
                );
            }
        }

        List<String> processed = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        String configuredProdBranch = repoConfig.prodBranch();
        String configuredDevBranch = repoConfig.devBranch();

        boolean isProdBranch = branch.equalsIgnoreCase(configuredProdBranch)
            || branch.endsWith("/" + configuredProdBranch)
            || branch.equalsIgnoreCase(repoConfig.defaultBranch())
            || branch.equalsIgnoreCase("main")
            || branch.equalsIgnoreCase("master");

        // 2. Parse and validate each changed AgentSpec
        for (Map.Entry<String, String> entry : changedSpecYamlFiles.entrySet()) {
            String path = entry.getKey();
            String yaml = entry.getValue();

            try {
                AgentSpec spec = SpecParser.parseYaml(yaml);
                String agentName = spec.metadata().name();

                // SAST Static Security Analysis
                var sastReport = sastAnalyzer.analyze(spec, Map.of());
                if (sastReport.hasCriticalOrHigh()) {
                    String sastErr = "SAST violations in " + path + ": " + sastReport.findings();
                    log.warn("Tenant {} agent {} failed SAST: {}", tenantId, agentName, sastErr);
                    errors.add(sastErr);
                    continue;
                }

                // Upfront resolution: fully resolve catalog models, tools, and MCP overlays
                AgentSpec resolvedSpec = gitOpsSyncService.resolveSpec(spec);

                // Deploy or Promote based on configurable branch
                if (isProdBranch && repoConfig.autoPromoteOnMerge()) {
                    // Fast-Forward First-to-Prod Atomic Promotion
                    gitOpsSyncService.deployToDev("pr-merge-" + commitSha, resolvedSpec);
                    gitOpsSyncService.setProdHead(agentName, resolvedSpec.metadata().version(), commitSha);
                    agentRepository.saveSpec(tenantId, resolvedSpec);
                    processed.add(agentName + " (PROD " + resolvedSpec.metadata().version() + ")");
                    log.info("Auto-promoted agent '{}' to Production from branch '{}' for tenant '{}'", agentName, branch, tenantId);
                } else {
                    // Deploy to Dev branch
                    gitOpsSyncService.deployToDev(branch, resolvedSpec);
                    agentRepository.saveSpec(tenantId, resolvedSpec);
                    processed.add(agentName + " (DEV branch " + branch + ")");
                    log.info("Deployed agent '{}' to Dev branch '{}' for tenant '{}'", agentName, branch, tenantId);
                }
            } catch (Exception e) {
                log.error("Failed to process spec at {}: {}", path, e.getMessage());
                errors.add("Error parsing " + path + ": " + e.getMessage());
            }
        }

        boolean overallSuccess = errors.isEmpty() && !processed.isEmpty();
        return new GitOpsWebhookResult(
            overallSuccess,
            tenantId,
            repoId,
            commitSha,
            branch,
            processed,
            errors,
            overallSuccess ? "Successfully synchronized " + processed.size() + " agent specs" : "Partial or failed synchronization"
        );
    }
}
