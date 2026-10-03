package com.agentplatform.ephemeral;

import com.agentplatform.lifecycle.SessionRouter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class EphemeralStateStoreTest {

    @Test
    @DisplayName("EphemeralStateStore: Supports distributed locks (setIfAbsent) and TTL expiry")
    void testDistributedLockAndTtl() throws InterruptedException {
        EphemeralStateStore store = new InMemoryEphemeralStateStore();

        // 1. Distributed lock / singleflight token mutex (setIfAbsent)
        boolean acquired = store.setIfAbsent("lock:mutex:user-1:zendesk", "locked", Duration.ofSeconds(10));
        assertThat(acquired).isTrue();

        // Second attempt to acquire lock fails
        boolean secondAttempt = store.setIfAbsent("lock:mutex:user-1:zendesk", "locked", Duration.ofSeconds(10));
        assertThat(secondAttempt).isFalse();

        // Release lock
        store.delete("lock:mutex:user-1:zendesk");
        assertThat(store.get("lock:mutex:user-1:zendesk")).isEmpty();

        // 2. TTL Expiry
        store.set("cache:prefix:hash123", "cached_response", Duration.ofMillis(50));
        assertThat(store.get("cache:prefix:hash123")).contains("cached_response");

        Thread.sleep(60);
        assertThat(store.get("cache:prefix:hash123")).isEmpty();
    }

    @Test
    @DisplayName("SessionRouter: Seamlessly uses EphemeralStateStore for in-flight session lease pinning")
    void testSessionRouterWithEphemeralStore() {
        EphemeralStateStore ephemeralStore = new InMemoryEphemeralStateStore();
        SessionRouter router = new SessionRouter(ephemeralStore);

        String sessionId = "sess-user-999";
        String agentName = "customer-support-agent";

        // Initial resolution pins version "1.0.0" into EphemeralStore
        String resolvedV1 = router.resolveVersion(sessionId, agentName, "1.0.0");
        assertThat(resolvedV1).isEqualTo("1.0.0");

        // Verify it was stored in ephemeral store
        assertThat(ephemeralStore.getSessionPinnedVersion(sessionId, agentName)).contains("1.0.0");

        // Live deployment updates active production to "1.1.0"
        // But the in-flight session MUST remain pinned to "1.0.0"
        String resolvedV2 = router.resolveVersion(sessionId, agentName, "1.1.0");
        assertThat(resolvedV2).isEqualTo("1.0.0");

        // A new fresh session gets the new active production version
        String newSessionId = "sess-new-111";
        String newResolved = router.resolveVersion(newSessionId, agentName, "1.1.0");
        assertThat(newResolved).isEqualTo("1.1.0");
    }
}
