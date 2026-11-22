package com.agentplatform.repository;

import com.agentplatform.spec.model.AgentSpec;
import java.util.List;
import java.util.Optional;

/**
 * Interface-driven repository for Agent Specifications.
 * Decouples domain logic from physical database engines (DynamoDB vs SQLite/In-Memory).
 */
public interface AgentRepository {

    Optional<AgentSpec> getSpec(String tenantId, String agentName, String version);

    List<AgentSpec> listVersions(String tenantId, String agentName);

    List<AgentSpec> listActiveByEnvironment(String tenantId, String environment);

    List<AgentSpec> listAllSpecs(String tenantId);

    AgentSpec saveSpec(String tenantId, AgentSpec spec);

    void updateStatus(String tenantId, String agentName, String version, String status);
}
