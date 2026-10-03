package com.agentplatform.security.tokenbroker;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Centralized Singleflight Token Broker.
 * Prevents RFC 6819 OAuth2 Refresh Token Family Revocation during parallel tool fan-out.
 * Coalesces concurrent refresh calls for the same (userId, targetService) into a single flight.
 */
public class TokenBroker {

    private final Map<TokenKey, UserToken> tokenStore = new ConcurrentHashMap<>();
    private final Map<TokenKey, CompletableFuture<UserToken>> inFlightRefreshes = new ConcurrentHashMap<>();

    private static final long PREEMPTIVE_REFRESH_SECONDS = 300; // 5 minutes

    public record TokenKey(String userId, String targetService) {}

    public record UserToken(
        String accessToken,
        String refreshToken,
        Instant expiresAt,
        String tokenType
    ) {
        public boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }

        public boolean needsPreemptiveRefresh() {
            return Instant.now().plusSeconds(PREEMPTIVE_REFRESH_SECONDS).isAfter(expiresAt);
        }
    }

    /**
     * Registers an initial token pair for a user and target service.
     */
    public void registerToken(String userId, String targetService, String accessToken, String refreshToken, Instant expiresAt) {
        tokenStore.put(new TokenKey(userId, targetService), new UserToken(accessToken, refreshToken, expiresAt, "Bearer"));
    }

    /**
     * Resolves a valid access token. If expired or nearing expiration, executes a single-flight
     * refresh using the supplied refreshFunction. Concurrent callers share the exact same refresh promise.
     */
    public CompletableFuture<String> getValidAccessToken(
        String userId, 
        String targetService, 
        Function<UserToken, CompletableFuture<UserToken>> refreshFunction
    ) {
        TokenKey key = new TokenKey(userId, targetService);
        UserToken currentToken = tokenStore.get(key);

        if (currentToken == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "No token registered for user: " + userId + " and service: " + targetService
            ));
        }

        // Token is healthy and does not need refresh
        if (!currentToken.needsPreemptiveRefresh()) {
            return CompletableFuture.completedFuture(currentToken.accessToken());
        }

        // Single-Flight Coalescing: Only one thread executes the refresh call
        return inFlightRefreshes.computeIfAbsent(key, k -> {
            return refreshFunction.apply(currentToken)
                .thenApply(newToken -> {
                    tokenStore.put(k, newToken);
                    return newToken;
                })
                .whenComplete((res, err) -> inFlightRefreshes.remove(k));
        }).thenApply(UserToken::accessToken);
    }

    public int getInFlightCount() {
        return inFlightRefreshes.size();
    }
}
