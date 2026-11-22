package com.agentplatform.security.auth;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * High-performance concurrent in-memory user repository implementation.
 * Provides thread-safe user management with O(1) primary key and email lookups.
 */
public class InMemoryUserRepository implements UserRepository {

    private final Map<String, UserAccount> usersByTenantAndId = new ConcurrentHashMap<>();
    private final Map<String, String> idByTenantAndEmail = new ConcurrentHashMap<>();

    private String makeIdKey(String tenantId, String userId) {
        return tenantId + "#" + userId;
    }

    private String makeEmailKey(String tenantId, String email) {
        return tenantId + "#" + email.toLowerCase(Locale.ROOT);
    }

    @Override
    public UserAccount saveUser(UserAccount account) {
        String idKey = makeIdKey(account.tenantId(), account.userId());
        String emailKey = makeEmailKey(account.tenantId(), account.email());

        usersByTenantAndId.put(idKey, account);
        idByTenantAndEmail.put(emailKey, account.userId());
        return account;
    }

    @Override
    public Optional<UserAccount> findByUserId(String tenantId, String userId) {
        return Optional.ofNullable(usersByTenantAndId.get(makeIdKey(tenantId, userId)));
    }

    @Override
    public Optional<UserAccount> findByEmail(String tenantId, String email) {
        String userId = idByTenantAndEmail.get(makeEmailKey(tenantId, email));
        if (userId == null) {
            return Optional.empty();
        }
        return findByUserId(tenantId, userId);
    }

    @Override
    public List<UserAccount> listUsers(String tenantId) {
        String prefix = tenantId + "#";
        return usersByTenantAndId.entrySet().stream()
            .filter(e -> e.getKey().startsWith(prefix))
            .map(Map.Entry::getValue)
            .sorted(Comparator.comparing(UserAccount::createdAt).reversed())
            .toList();
    }

    @Override
    public void updateUserGroups(String tenantId, String userId, List<String> groups) {
        String key = makeIdKey(tenantId, userId);
        UserAccount current = usersByTenantAndId.get(key);
        if (current != null) {
            UserAccount updated = new UserAccount(
                current.userId(),
                current.tenantId(),
                current.email(),
                current.name(),
                current.avatarUrl(),
                current.provider(),
                groups,
                current.isSystemAdmin(),
                current.status(),
                current.createdAt(),
                current.lastLoginAt()
            );
            saveUser(updated);
        }
    }

    @Override
    public void updateUserStatus(String tenantId, String userId, String status) {
        String key = makeIdKey(tenantId, userId);
        UserAccount current = usersByTenantAndId.get(key);
        if (current != null) {
            UserAccount updated = new UserAccount(
                current.userId(),
                current.tenantId(),
                current.email(),
                current.name(),
                current.avatarUrl(),
                current.provider(),
                current.groups(),
                current.isSystemAdmin(),
                status,
                current.createdAt(),
                current.lastLoginAt()
            );
            saveUser(updated);
        }
    }
}
