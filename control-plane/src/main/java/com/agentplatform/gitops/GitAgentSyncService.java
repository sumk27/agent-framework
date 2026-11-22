package com.agentplatform.gitops;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.security.sast.AgentSASTAnalyzer;
import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.parser.SpecParser;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Git-First Declarative Agent Ingestion & Cache Sync Service.
 *
 * Implements a Git-centric architecture where all agent definitions sit in Git repositories.
 * On application boot and upon webhook/sync triggers, this service automatically reads
 * YAML agent specs directly from Git into the fast in-memory / Redis cache, ensuring
 * runtime APIs and the UI serve declarative, version-controlled definitions with zero ceremony.
 * Supports distinct, configurable Git branches for Dev and Prod environments.
 */
public class GitAgentSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitAgentSyncService.class);

    public record GitSyncReport(
        boolean success,
        String branch,
        String environment,
        String commitSha,
        int agentsLoaded,
        List<String> agentNames,
        List<String> errors,
        String message
    ) {
        public GitSyncReport(
            boolean success,
            String branch,
            String commitSha,
            int agentsLoaded,
            List<String> agentNames,
            List<String> errors,
            String message
        ) {
            this(success, branch, "dev", commitSha, agentsLoaded, agentNames, errors, message);
        }
    }

    private final AgentRepository agentRepo;
    private final GitOpsSyncService gitopsService;
    private final AgentSASTAnalyzer sastAnalyzer;
    private final String agentsDirectoryPath;
    private final String devBranch;
    private final String prodBranch;
    private final @Nullable DistributedCacheSyncCoordinator syncCoordinator;

    public GitAgentSyncService(
        AgentRepository agentRepo,
        GitOpsSyncService gitopsService,
        AgentSASTAnalyzer sastAnalyzer,
        @Value("${agentplatform.git.agents-path:agents}") String agentsDirectoryPath
    ) {
        this(agentRepo, gitopsService, sastAnalyzer, agentsDirectoryPath, "dev", "main", null);
    }

    public GitAgentSyncService(
        AgentRepository agentRepo,
        GitOpsSyncService gitopsService,
        AgentSASTAnalyzer sastAnalyzer,
        @Value("${agentplatform.git.agents-path:agents}") String agentsDirectoryPath,
        @Value("${agentplatform.git.dev-branch:dev}") String devBranch,
        @Value("${agentplatform.git.prod-branch:main}") String prodBranch
    ) {
        this(agentRepo, gitopsService, sastAnalyzer, agentsDirectoryPath, devBranch, prodBranch, null);
    }

    public GitAgentSyncService(
        AgentRepository agentRepo,
        GitOpsSyncService gitopsService,
        AgentSASTAnalyzer sastAnalyzer,
        @Value("${agentplatform.git.agents-path:agents}") String agentsDirectoryPath,
        @Value("${agentplatform.git.dev-branch:dev}") String devBranch,
        @Value("${agentplatform.git.prod-branch:main}") String prodBranch,
        @Nullable DistributedCacheSyncCoordinator syncCoordinator
    ) {
        this.agentRepo = agentRepo;
        this.gitopsService = gitopsService;
        this.sastAnalyzer = sastAnalyzer;
        this.agentsDirectoryPath = agentsDirectoryPath;
        this.devBranch = (devBranch == null || devBranch.isBlank()) ? "dev" : devBranch;
        this.prodBranch = (prodBranch == null || prodBranch.isBlank()) ? "main" : prodBranch;
        this.syncCoordinator = syncCoordinator;
    }

    public String getDevBranch() {
        return devBranch;
    }

    public String getProdBranch() {
        return prodBranch;
    }

    /**
     * Automatically primes in-memory and Redis caches from Git on application boot.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        log.info("Git-First Agent Bootstrap: Priming in-memory/Redis state from Git definitions (devBranch='{}', prodBranch='{}')...",
            devBranch, prodBranch);
        GitSyncReport report = syncAllFromGit();
        log.info("Git-First Agent Bootstrap completed: {} agents loaded from branch '{}' [{}] (commit: {})",
            report.agentsLoaded(), report.branch(), report.environment(), report.commitSha());
    }

    /**
     * Resolves the current Git branch and commit SHA from the repository filesystem.
     */
    public String resolveCurrentGitBranch() {
        try {
            Path headFile = Path.of(".git/HEAD");
            if (Files.exists(headFile)) {
                String content = Files.readString(headFile).trim();
                if (content.startsWith("ref: refs/heads/")) {
                    return content.substring("ref: refs/heads/".length());
                }
            }
        } catch (Exception e) {
            log.debug("Could not read .git/HEAD: {}", e.getMessage());
        }
        return prodBranch;
    }

    public String resolveCurrentCommitSha() {
        try {
            String branch = resolveCurrentGitBranch();
            Path refFile = Path.of(".git/refs/heads/" + branch);
            if (Files.exists(refFile)) {
                return Files.readString(refFile).trim();
            }
        } catch (Exception e) {
            log.debug("Could not read git ref file: {}", e.getMessage());
        }
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Scans Git paths, parses all YAML agent specifications, validates SAST rules,
     * and hydrates in-memory and Redis persistence stores.
     */
    public GitSyncReport syncAllFromGit() {
        return syncFromGit(null, null);
    }

    /**
     * Scans Git paths with configurable branch and environment targeting (Dev vs Prod).
     */
    public GitSyncReport syncFromGit(@Nullable String branchOverride, @Nullable String environmentOverride) {
        List<String> loadedAgents = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        String branch = (branchOverride != null && !branchOverride.isBlank())
            ? branchOverride
            : resolveCurrentGitBranch();
        String commitSha = resolveCurrentCommitSha();

        // Resolve environment based on configurable branch or explicit override
        String resolvedEnv;
        if (environmentOverride != null && !environmentOverride.isBlank()) {
            resolvedEnv = environmentOverride.toLowerCase(Locale.ROOT);
        } else if (branch.equalsIgnoreCase(prodBranch)
            || branch.endsWith("/" + prodBranch)
            || branch.equalsIgnoreCase("main")
            || branch.equalsIgnoreCase("master")
            || branch.equalsIgnoreCase("prod")
            || branch.equalsIgnoreCase("production")) {
            resolvedEnv = "prod";
        } else {
            resolvedEnv = "dev";
        }

        List<Path> candidateDirs = List.of(
            Path.of(agentsDirectoryPath),
            Path.of("../" + agentsDirectoryPath),
            Path.of("examples/customer-support"),
            Path.of("../examples/customer-support")
        );

        Set<Path> visitedFiles = new HashSet<>();

        for (Path dir : candidateDirs) {
            if (!Files.exists(dir) || !Files.isDirectory(dir)) {
                continue;
            }

            try (var stream = Files.walk(dir)) {
                stream.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml"))
                      .forEach(file -> {
                          if (visitedFiles.add(file.toAbsolutePath().normalize())) {
                              try {
                                  String yaml = Files.readString(file);
                                  AgentSpec spec = SpecParser.parseYaml(yaml);
                                  String name = spec.metadata().name();

                                  // SAST Analysis
                                  var sastReport = sastAnalyzer.analyze(spec, Map.of());
                                  if (sastReport.hasCriticalOrHigh()) {
                                      String err = "Agent '" + name + "' in " + file.getFileName() + " failed SAST: " + sastReport.findings();
                                      log.warn(err);
                                      errors.add(err);
                                      return;
                                  }

                                  // Upfront resolution: fully resolve catalog models, tools, and MCP overlays
                                  AgentSpec resolvedSpec = gitopsService.resolveSpec(spec);

                                  // Hydrate in-memory and Redis caches according to environment & branch
                                  agentRepo.saveSpec("default-tenant", resolvedSpec);
                                  if ("prod".equalsIgnoreCase(resolvedEnv)) {
                                      gitopsService.setProdHead(name, resolvedSpec.metadata().version(), commitSha);
                                      gitopsService.deployToDev("prod-release", resolvedSpec);
                                      loadedAgents.add(name + "@" + resolvedSpec.metadata().version() + " (PROD on " + branch + ")");
                                      log.info("Ingested Git agent '{}' (v{}) as PROD (branch: {}) into Memory/Redis from {}",
                                          name, resolvedSpec.metadata().version(), branch, file.getFileName());
                                  } else {
                                      gitopsService.deployToDev(branch, resolvedSpec);
                                      // Initialize prod head baseline if absent
                                      if (gitopsService.getProdHead(name).isEmpty()) {
                                          gitopsService.setProdHead(name, resolvedSpec.metadata().version(), commitSha);
                                      }
                                      loadedAgents.add(name + "@" + resolvedSpec.metadata().version() + " (DEV on " + branch + ")");
                                      log.info("Ingested Git agent '{}' (v{}) as DEV (branch: {}) into Memory/Redis from {}",
                                          name, resolvedSpec.metadata().version(), branch, file.getFileName());
                                  }
                              } catch (Exception e) {
                                  String err = "Failed to parse spec in " + file + ": " + e.getMessage();
                                  log.error(err, e);
                                  errors.add(err);
                              }
                          }
                      });
            } catch (IOException e) {
                log.warn("Failed scanning directory {}: {}", dir, e.getMessage());
            }
        }

        boolean success = errors.isEmpty() && !loadedAgents.isEmpty();
        if (success && syncCoordinator != null) {
            syncCoordinator.broadcastSync(branch, resolvedEnv, commitSha, loadedAgents);
        }
        return new GitSyncReport(
            success,
            branch,
            resolvedEnv,
            commitSha,
            loadedAgents.size(),
            loadedAgents,
            errors,
            success
                ? "Successfully synchronized " + loadedAgents.size() + " agent definitions from Git branch '" + branch + "' (" + resolvedEnv + ") into Memory/Redis"
                : "Synchronized with " + errors.size() + " errors"
        );
    }
}
