package com.agentplatform.security.auth;

import java.util.List;
import java.util.Optional;

/**
 * Storage repository interface for enterprise user accounts.
 */
public interface UserRepository {

    UserAccount saveUser(UserAccount account);

    Optional<UserAccount> findByUserId(String tenantId, String userId);

    Optional<UserAccount> findByEmail(String tenantId, String email);

    List<UserAccount> listUsers(String tenantId);

    void updateUserGroups(String tenantId, String userId, List<String> groups);

    void updateUserStatus(String tenantId, String userId, String status);
}
