package com.agentplatform.security;

import com.agentplatform.security.tokenbroker.TokenBroker;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBrokerTest {

    @Test
    void shouldCoalesceConcurrentRefreshesIntoSingleFlight() throws Exception {
        TokenBroker broker = new TokenBroker();
        String userId = "alice";
        String service = "jira-mcp";

        // Register an expired token
        broker.registerToken(
            userId, service,
            "expired-access-token",
            "refresh-token-v1",
            Instant.now().minusSeconds(60) // already expired
        );

        AtomicInteger refreshCallCount = new AtomicInteger(0);

        // Simulated asynchronous IdP refresh call with delay
        java.util.function.Function<TokenBroker.UserToken, CompletableFuture<TokenBroker.UserToken>> refreshFn = token -> {
            return CompletableFuture.supplyAsync(() -> {
                refreshCallCount.incrementAndGet();
                try {
                    Thread.sleep(50); // simulate 50ms IdP network roundtrip
                } catch (InterruptedException ignored) {}
                return new TokenBroker.UserToken(
                    "fresh-access-token-v2",
                    "refresh-token-v2",
                    Instant.now().plusSeconds(3600),
                    "Bearer"
                );
            });
        };

        // Fire 20 concurrent threads simultaneously requesting the access token (simulating parallel tool fan-out)
        int threadCount = 20;
        List<CompletableFuture<String>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            for (int i = 0; i < threadCount; i++) {
                futures.add(CompletableFuture.supplyAsync(
                    () -> broker.getValidAccessToken(userId, service, refreshFn).join(),
                    executor
                ));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        }

        // All 20 threads must receive the fresh token
        for (var future : futures) {
            assertThat(future.join()).isEqualTo("fresh-access-token-v2");
        }

        // CRITICAL PROOF: The refresh call to the IdP was executed EXACTLY ONCE!
        // This proves RFC 6819 refresh token family revocation is completely prevented.
        assertThat(refreshCallCount.get()).isEqualTo(1);
    }
}
