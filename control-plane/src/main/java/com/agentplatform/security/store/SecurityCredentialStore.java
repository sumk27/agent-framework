package com.agentplatform.security.store;

import java.util.List;
import java.util.Optional;

/**
 * Interface-Driven Security & Credentials Store.
 * Decoupled from execution telemetry to allow isolation in dedicated security stores
 * (e.g. Amazon DynamoDB Single-Table or PostgreSQL).
 */
public interface SecurityCredentialStore {

    /**
     * Persists or updates a scoped credential (Global, Org, Group, User).
     */
    void saveCredential(CredentialRecord credential);

    /**
     * Resolves a scoped credential.
     */
    Optional<CredentialRecord> getCredential(String tenantId, String scopeType, String scopeId, String serviceName);

    /**
     * Deletes a credential.
     */
    void deleteCredential(String tenantId, String scopeType, String scopeId, String serviceName);

    /**
     * Persists or updates an RBAC policy for a user or group.
     */
    void savePolicy(RBACPolicyRecord policy);

    /**
     * Retrieves an RBAC policy.
     */
    Optional<RBACPolicyRecord> getPolicy(String tenantId, String subjectType, String subjectId);

    /**
     * Lists all RBAC policies for a tenant.
     */
    List<RBACPolicyRecord> listPolicies(String tenantId);
}
