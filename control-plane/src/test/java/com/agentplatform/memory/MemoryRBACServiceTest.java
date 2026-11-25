package com.agentplatform.memory;

import com.agentplatform.security.rbac.RBACManager;
import com.agentplatform.spec.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("MemoryRBACService Enterprise Hard-Gate Tests")
class MemoryRBACServiceTest {

    private MemoryRBACService rbacService;

    @BeforeEach
    void setUp() {
        rbacService = new MemoryRBACService();
    }

    private AgentSpec createAgentSpec(String name, String ownerGroup, List<String> allowedGroups, List<MemoryClaimDef> claims) {
        return new AgentSpec(
            "agentplatform.io/v1alpha1",
            "AgentSpec",
            new MetadataDef(name, "1.0.0", null, "dev", "author", "desc", List.of()),
            null,
            null,
            new RBACConfig(ownerGroup, allowedGroups, List.of("sre-team"), false),
            Map.of(),
            List.of(),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "tool_calling",
            new MemoryConfig(true, null, ownerGroup, allowedGroups, "owner_only", claims, MemoryStorageConfig.defaultFast(), List.of())
        );
    }

    @Test
    @DisplayName("Private memory is always authorized for the agent itself")
    void privateMemoryAlwaysAuthorized() {
        AgentSpec spec = createAgentSpec("sre-bot", "sre-core", List.of("sre-core"), List.of());

        assertDoesNotThrow(() ->
            rbacService.validateAgentAccess(spec, "private", MemoryRBACService.MemoryAction.READ, null)
        );
        assertDoesNotThrow(() ->
            rbacService.validateAgentAccess(spec, "private", MemoryRBACService.MemoryAction.WRITE, null)
        );
    }

    @Test
    @DisplayName("Unclaimed shared memory key throws 403 MemoryAccessDeniedException")
    void unclaimedSharedKeyThrowsAccessDenied() {
        AgentSpec spec = createAgentSpec("sre-bot", "sre-core", List.of("sre-core"), List.of(
            new MemoryClaimDef("infra-incidents", MemoryClaimDef.AccessMode.READ_ONLY)
        ));

        MemoryAccessDeniedException ex = assertThrows(MemoryAccessDeniedException.class, () ->
            rbacService.validateAgentAccess(spec, "finance-payroll", MemoryRBACService.MemoryAction.READ, null)
        );

        assertEquals("finance-payroll", ex.memoryKey());
        assertEquals("READ", ex.attemptedAction());
        assertTrue(ex.getMessage().contains("did not declare or claim shared memory key"));
    }

    @Test
    @DisplayName("READ_ONLY claim strictly blocks write mutations")
    void readOnlyClaimBlocksWrite() {
        AgentSpec spec = createAgentSpec("triage-bot", "sre-support", List.of("sre-support"), List.of(
            new MemoryClaimDef("infra-incidents", MemoryClaimDef.AccessMode.READ_ONLY)
        ));

        // Read is permitted
        assertDoesNotThrow(() ->
            rbacService.validateAgentAccess(spec, "infra-incidents", MemoryRBACService.MemoryAction.READ, null)
        );

        // Write must fail hard gate
        MemoryAccessDeniedException ex = assertThrows(MemoryAccessDeniedException.class, () ->
            rbacService.validateAgentAccess(spec, "infra-incidents", MemoryRBACService.MemoryAction.WRITE, null)
        );

        assertEquals("infra-incidents", ex.memoryKey());
        assertEquals("WRITE", ex.attemptedAction());
        assertTrue(ex.getMessage().contains("holds a READ_ONLY claim"));
    }

    @Test
    @DisplayName("WriteAccess owner_only blocks reader agents even if in allowedGroups")
    void ownerOnlyBlocksAllowedGroupWrites() {
        AgentSpec spec = createAgentSpec("triage-bot", "reader-team", List.of("incident-readers"), List.of());

        MemoryConfig targetConfig = new MemoryConfig(
            true, "infra-incidents", "sre-admin", List.of("incident-readers"), "owner_only",
            List.of(), MemoryStorageConfig.defaultFast(), List.of()
        );

        // Read is allowed because incident-readers is in allowedGroups
        assertDoesNotThrow(() ->
            rbacService.validateAgentAccess(spec, "infra-incidents", MemoryRBACService.MemoryAction.READ, targetConfig)
        );

        // Write is blocked because writeAccess is owner_only and triage-bot is not sre-admin
        MemoryAccessDeniedException ex = assertThrows(MemoryAccessDeniedException.class, () ->
            rbacService.validateAgentAccess(spec, "infra-incidents", MemoryRBACService.MemoryAction.WRITE, targetConfig)
        );

        assertEquals("WRITE", ex.attemptedAction());
        assertTrue(ex.getMessage().contains("writeAccess='owner_only'"));
    }

    @Test
    @DisplayName("Field-level data masking strips non-public fields for readers but preserves for owners")
    void fieldMaskingPreservesPublicOnlyForReaders() {
        MemoryConfig config = new MemoryConfig(
            true, "infra-incidents", "sre-admin", List.of("reader-team"), "owner_only",
            List.of(), MemoryStorageConfig.defaultFast(), List.of("status", "incident_id", "severity")
        );

        Map<String, Object> rawData = Map.of(
            "incident_id", "INC-1092",
            "status", "ACTIVE",
            "severity", "SEV-1",
            "database_root_token", "SUPER_SECRET_TOKEN",
            "internal_ip", "10.0.4.99"
        );

        // Reader should see only public fields
        Map<String, Object> masked = rbacService.maskSensitiveFields(rawData, config, false);
        assertEquals(3, masked.size());
        assertEquals("INC-1092", masked.get("incident_id"));
        assertEquals("ACTIVE", masked.get("status"));
        assertEquals("SEV-1", masked.get("severity"));
        assertFalse(masked.containsKey("database_root_token"));
        assertFalse(masked.containsKey("internal_ip"));

        // Owner sees all fields unmasked
        Map<String, Object> ownerView = rbacService.maskSensitiveFields(rawData, config, true);
        assertEquals(5, ownerView.size());
        assertEquals("SUPER_SECRET_TOKEN", ownerView.get("database_root_token"));
    }

    @Test
    @DisplayName("User principal validation respects RBAC and admin bypass")
    void userPrincipalValidation() {
        MemoryConfig config = new MemoryConfig(
            true, "audit-log", "sec-ops", List.of("compliance-auditors"), "owner_only",
            List.of(), MemoryStorageConfig.defaultFast(), List.of()
        );

        RBACManager.UserPrincipal auditor = new RBACManager.UserPrincipal("alice", "org-1", List.of("compliance-auditors"), false);
        RBACManager.UserPrincipal admin = new RBACManager.UserPrincipal("root", "org-1", List.of(), true);
        RBACManager.UserPrincipal outsider = new RBACManager.UserPrincipal("mallory", "org-1", List.of("random-users"), false);

        // Auditor can read
        assertDoesNotThrow(() ->
            rbacService.validateUserPrincipalAccess(auditor, "audit-log", config, MemoryRBACService.MemoryAction.READ)
        );

        // Auditor cannot write to owner_only memory
        assertThrows(MemoryAccessDeniedException.class, () ->
            rbacService.validateUserPrincipalAccess(auditor, "audit-log", config, MemoryRBACService.MemoryAction.WRITE)
        );

        // Outsider cannot even read
        assertThrows(MemoryAccessDeniedException.class, () ->
            rbacService.validateUserPrincipalAccess(outsider, "audit-log", config, MemoryRBACService.MemoryAction.READ)
        );

        // Admin bypass can do both read and write
        assertDoesNotThrow(() ->
            rbacService.validateUserPrincipalAccess(admin, "audit-log", config, MemoryRBACService.MemoryAction.READ)
        );
        assertDoesNotThrow(() ->
            rbacService.validateUserPrincipalAccess(admin, "audit-log", config, MemoryRBACService.MemoryAction.WRITE)
        );
    }

    @Test
    @DisplayName("Group-scoped physical key resolution matches group:tenant:group:memory:topic")
    void groupScopedPhysicalKeyResolution() {
        String physKey = rbacService.resolvePhysicalKey("tenant-acme", "sre-agent", "sre-team/infra-incidents");
        assertEquals("group:tenant-acme:sre-team:memory:infra-incidents", physKey);

        String privateKey = rbacService.resolvePhysicalKey("tenant-acme", "sre-agent", "private");
        assertEquals("agent:tenant-acme:sre-agent:private", privateKey);
    }

    @Test
    @DisplayName("Same-group agents have automatic access to team blackboards without explicit claim")
    void sameGroupAgentsHaveAutomaticAccess() {
        AgentSpec sreAgent = createAgentSpec("sre-bot", "sre-team", List.of("sre-team"), List.of());

        // sre-bot belongs to sre-team, so sre-team/infra-incidents is allowed automatically!
        assertDoesNotThrow(() ->
            rbacService.validateAgentAccess(sreAgent, "sre-team/infra-incidents", MemoryRBACService.MemoryAction.READ, null)
        );
        assertDoesNotThrow(() ->
            rbacService.validateAgentAccess(sreAgent, "sre-team/infra-incidents", MemoryRBACService.MemoryAction.WRITE, null)
        );

        // Outside group without claim throws AccessDeniedException
        AgentSpec supportAgent = createAgentSpec("support-bot", "support-team", List.of("support-team"), List.of());
        assertThrows(MemoryAccessDeniedException.class, () ->
            rbacService.validateAgentAccess(supportAgent, "sre-team/infra-incidents", MemoryRBACService.MemoryAction.READ, null)
        );
    }
}
