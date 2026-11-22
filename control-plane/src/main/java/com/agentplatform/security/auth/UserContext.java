package com.agentplatform.security.auth;

import com.agentplatform.security.rbac.HierarchicalRbacEvaluator.UserPrincipal;
import org.jspecify.annotations.Nullable;

/**
 * Thread-local security context holding the currently authenticated UserPrincipal.
 */
public final class UserContext {

    private static final ThreadLocal<@Nullable UserPrincipal> CURRENT_USER = new ThreadLocal<>();

    private UserContext() {}

    public static void set(UserPrincipal principal) {
        CURRENT_USER.set(principal);
    }

    public static @Nullable UserPrincipal get() {
        return CURRENT_USER.get();
    }

    public static void clear() {
        CURRENT_USER.remove();
    }
}
