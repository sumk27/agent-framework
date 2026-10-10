package com.agentplatform.repository;

/**
 * Composite storage interface combining AgentRepository, RunRepository, and CheckpointStore.
 * Enables single-bean registration in Spring Boot while satisfying all three repository contracts.
 */
public interface PlatformStorage extends AgentRepository, RunRepository, CheckpointStore {
}
