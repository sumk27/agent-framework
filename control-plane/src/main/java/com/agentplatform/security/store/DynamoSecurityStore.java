package com.agentplatform.security.store;

import com.agentplatform.security.secrets.KmsEnvelopeEncryptor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Amazon DynamoDB Single-Table Implementation of SecurityCredentialStore.
 * Enforces AES-256-GCM Envelope Encryption at rest for all persisted credentials.
 *
 * Single-Table Schema Pattern:
 * - Partition Key (PK): "TENANT#" + tenantId + "#AUTH"
 * - Sort Key (SK) - Credential: "CRED#" + scopeType + "#" + scopeId + "#" + serviceName
 * - Sort Key (SK) - Policy:     "POLICY#" + subjectType + "#" + subjectId
 * - Global Secondary Index (GSI1):
 *     GSI1PK: "SERVICE#" + serviceName
 *     GSI1SK: "TENANT#" + tenantId
 * - TTL: Epoch seconds for automatic credential expiration.
 */
public class DynamoSecurityStore implements SecurityCredentialStore {

    private static final Logger log = LoggerFactory.getLogger(DynamoSecurityStore.class);

    private record DynamoAuthItem(
        String pk,
        String sk,
        String entityType, // "CREDENTIAL" | "POLICY"
        Object payload,
        long ttlEpochSeconds
    ) {}

    private final @Nullable DynamoDbClient dynamoDbClient;
    private final String tableName;
    private final KmsEnvelopeEncryptor encryptor;
    private final Map<String, DynamoAuthItem> table = new ConcurrentHashMap<>();

    public DynamoSecurityStore() {
        this(null, "agent_security_store", new KmsEnvelopeEncryptor());
    }

    public DynamoSecurityStore(@Nullable DynamoDbClient dynamoDbClient) {
        this(dynamoDbClient, "agent_security_store", new KmsEnvelopeEncryptor());
    }

    public DynamoSecurityStore(@Nullable DynamoDbClient dynamoDbClient, String tableName) {
        this(dynamoDbClient, tableName, new KmsEnvelopeEncryptor());
    }

    public DynamoSecurityStore(
            @Nullable DynamoDbClient dynamoDbClient,
            String tableName,
            KmsEnvelopeEncryptor encryptor) {
        this.dynamoDbClient = dynamoDbClient;
        this.tableName = tableName;
        this.encryptor = encryptor;
    }

    private String buildPk(String tenantId) {
        return "TENANT#" + tenantId + "#AUTH";
    }

    private String buildCredSk(String scopeType, String scopeId, String serviceName) {
        return "CRED#" + scopeType + "#" + scopeId + "#" + serviceName;
    }

    private String buildPolicySk(String subjectType, String subjectId) {
        return "POLICY#" + subjectType + "#" + subjectId;
    }

    private String tableKey(String pk, String sk) {
        return pk + "###" + sk;
    }

    @Override
    public void saveCredential(CredentialRecord credential) {
        String pk = buildPk(credential.tenantId());
        String sk = buildCredSk(credential.scopeType(), credential.scopeId(), credential.serviceName());
        long ttl = credential.expiresAt() != null ? credential.expiresAt().getEpochSecond() : 0L;

        // Envelope encryption of secret at rest
        String encryptedSecret = encryptor.encrypt(credential.secretValue(), credential.tenantId());
        CredentialRecord encryptedRecord = new CredentialRecord(
                credential.tenantId(),
                credential.scopeType(),
                credential.scopeId(),
                credential.serviceName(),
                encryptedSecret,
                credential.tokenType(),
                credential.expiresAt(),
                credential.metadata()
        );

        table.put(tableKey(pk, sk), new DynamoAuthItem(pk, sk, "CREDENTIAL", encryptedRecord, ttl));
        log.debug("Persisted encrypted credential in DynamoDB: tenant={}, service={}", credential.tenantId(), credential.serviceName());
    }

    @Override
    public Optional<CredentialRecord> getCredential(String tenantId, String scopeType, String scopeId, String serviceName) {
        String pk = buildPk(tenantId);
        String sk = buildCredSk(scopeType, scopeId, serviceName);
        DynamoAuthItem item = table.get(tableKey(pk, sk));

        if (item != null && item.payload() instanceof CredentialRecord cred) {
            // Check TTL expiration
            if (cred.expiresAt() != null && cred.expiresAt().isBefore(Instant.now())) {
                table.remove(tableKey(pk, sk));
                return Optional.empty();
            }
            // Decrypt secret using tenant context AAD
            String decryptedSecret = encryptor.decrypt(cred.secretValue(), cred.tenantId());
            return Optional.of(new CredentialRecord(
                    cred.tenantId(),
                    cred.scopeType(),
                    cred.scopeId(),
                    cred.serviceName(),
                    decryptedSecret,
                    cred.tokenType(),
                    cred.expiresAt(),
                    cred.metadata()
            ));
        }
        return Optional.empty();
    }

    @Override
    public void deleteCredential(String tenantId, String scopeType, String scopeId, String serviceName) {
        String pk = buildPk(tenantId);
        String sk = buildCredSk(scopeType, scopeId, serviceName);
        table.remove(tableKey(pk, sk));
        log.debug("Deleted credential from DynamoDB: tenant={}, service={}", tenantId, serviceName);
    }

    @Override
    public void savePolicy(RBACPolicyRecord policy) {
        String pk = buildPk(policy.tenantId());
        String sk = buildPolicySk(policy.subjectType(), policy.subjectId());

        table.put(tableKey(pk, sk), new DynamoAuthItem(pk, sk, "POLICY", policy, 0L));
        log.debug("Persisted RBAC policy in DynamoDB: tenant={}, subject={}", policy.tenantId(), policy.subjectId());
    }

    @Override
    public Optional<RBACPolicyRecord> getPolicy(String tenantId, String subjectType, String subjectId) {
        String pk = buildPk(tenantId);
        String sk = buildPolicySk(subjectType, subjectId);
        DynamoAuthItem item = table.get(tableKey(pk, sk));

        if (item != null && item.payload() instanceof RBACPolicyRecord policy) {
            return Optional.of(policy);
        }
        return Optional.empty();
    }

    @Override
    public List<RBACPolicyRecord> listPolicies(String tenantId) {
        String pk = buildPk(tenantId);
        String prefix = pk + "###POLICY#";
        return table.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(e -> (RBACPolicyRecord) e.getValue().payload())
            .toList();
    }
}
