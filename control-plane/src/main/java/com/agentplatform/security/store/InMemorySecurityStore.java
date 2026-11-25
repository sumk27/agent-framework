package com.agentplatform.security.store;

import com.agentplatform.security.secrets.KmsEnvelopeEncryptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-Memory Implementation of SecurityCredentialStore for testing.
 * Enforces AES-256-GCM Envelope Encryption at rest for stored credentials.
 */
public class InMemorySecurityStore implements SecurityCredentialStore {

    private final KmsEnvelopeEncryptor encryptor;
    private final Map<String, CredentialRecord> credentials = new ConcurrentHashMap<>();
    private final Map<String, RBACPolicyRecord> policies = new ConcurrentHashMap<>();

    public InMemorySecurityStore() {
        this(new KmsEnvelopeEncryptor());
    }

    public InMemorySecurityStore(KmsEnvelopeEncryptor encryptor) {
        this.encryptor = encryptor;
    }

    private String credKey(String tenantId, String scopeType, String scopeId, String serviceName) {
        return tenantId + "#" + scopeType + "#" + scopeId + "#" + serviceName;
    }

    private String policyKey(String tenantId, String subjectType, String subjectId) {
        return tenantId + "#" + subjectType + "#" + subjectId;
    }

    @Override
    public void saveCredential(CredentialRecord credential) {
        String encryptedSecret = encryptor.encrypt(credential.secretValue(), credential.tenantId());
        CredentialRecord secureRecord = new CredentialRecord(
                credential.tenantId(),
                credential.scopeType(),
                credential.scopeId(),
                credential.serviceName(),
                encryptedSecret,
                credential.tokenType(),
                credential.expiresAt(),
                credential.metadata()
        );
        credentials.put(credKey(credential.tenantId(), credential.scopeType(), credential.scopeId(), credential.serviceName()), secureRecord);
    }

    @Override
    public Optional<CredentialRecord> getCredential(String tenantId, String scopeType, String scopeId, String serviceName) {
        CredentialRecord stored = credentials.get(credKey(tenantId, scopeType, scopeId, serviceName));
        if (stored == null) {
            return Optional.empty();
        }
        String decryptedSecret = encryptor.decrypt(stored.secretValue(), stored.tenantId());
        return Optional.of(new CredentialRecord(
                stored.tenantId(),
                stored.scopeType(),
                stored.scopeId(),
                stored.serviceName(),
                decryptedSecret,
                stored.tokenType(),
                stored.expiresAt(),
                stored.metadata()
        ));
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
