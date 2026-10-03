package com.agentplatform.security.store;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-Memory Implementation of SecurityCredentialStore for testing.
 */
public class InMemorySecurityStore implements SecurityCredentialStore {

    private final Map<String, CredentialRecord> credentials = new ConcurrentHashMap<>();
    private final Map<String, RBACPolicyRecord> policies = new ConcurrentHashMap<>();

    private String credKey(String tenantId, String scopeType, String scopeId, String serviceName) {
        return tenantId + "#" + scopeType + "#" + scopeId + "#" + serviceName;
    }

    private String policyKey(String tenantId, String subjectType, String subjectId) {
        return tenantId + "#" + subjectType + "#" + subjectId;
    }

    @Override
    public void saveCredential(CredentialRecord credential) {
        credentials.put(credKey(credential.tenantId(), credential.scopeType(), credential.scopeId(), credential.serviceName()), credential);
    }

    @Override
    public Optional<CredentialRecord> getCredential(String tenantId, String scopeType, String scopeId, String serviceName) {
        return Optional.ofNullable(credentials.get(credKey(tenantId, scopeType, scopeId, serviceName)));
    }

    @Override
    public void deleteCredential(String tenantId, String scopeType, String scopeId, String serviceName) {
        credentials.remove(credKey(tenantId, scopeType, scopeId, serviceName));
    }

    @Override
    public void savePolicy(RBACPolicyRecord policy) {
        policies.put(policyKey(policy.tenantId(), policy.subjectType(), policy.subjectId()), policy);
    }

    @Override
    public Optional<RBACPolicyRecord> getPolicy(String tenantId, String subjectType, String subjectId) {
        return Optional.ofNullable(policies.get(policyKey(tenantId, subjectType, subjectId)));
    }

    @Override
    public List<RBACPolicyRecord> listPolicies(String tenantId) {
        String prefix = tenantId + "#";
        return policies.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .toList();
    }
}
