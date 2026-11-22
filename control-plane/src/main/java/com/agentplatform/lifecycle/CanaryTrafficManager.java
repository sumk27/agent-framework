package com.agentplatform.lifecycle;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Canary Traffic Router & Circuit Breaker.
 * Splits traffic between stable and candidate releases and automatically rolls back
 * if error rates exceed safety thresholds.
 */
public class CanaryTrafficManager {

    private final String stableVersion;
    private final String candidateVersion;
    private volatile double canaryWeightPercentage; // e.g. 10.0 for 10%
    private volatile boolean circuitTripped = false;

    private final AtomicInteger totalCanaryRequests = new AtomicInteger(0);
    private final AtomicInteger failedCanaryRequests = new AtomicInteger(0);
    private final java.util.List<java.util.function.Consumer<String>> tripListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static final double MAX_ALLOWED_ERROR_RATE = 0.05; // 5%

    public CanaryTrafficManager(String stableVersion, String candidateVersion, double canaryWeightPercentage) {
        this.stableVersion = stableVersion;
        this.candidateVersion = candidateVersion;
        this.canaryWeightPercentage = canaryWeightPercentage;
    }

    /**
     * Determines whether a new session routes to stable or canary version.
     */
    public String selectVersionForNewSession(double deterministicHashRoll) {
        if (circuitTripped || canaryWeightPercentage <= 0.0) {
            return stableVersion;
        }

        // deterministicHashRoll is between 0.0 and 100.0
        if (deterministicHashRoll < canaryWeightPercentage) {
            totalCanaryRequests.incrementAndGet();
            return candidateVersion;
        }
        return stableVersion;
    }

    /**
     * Records execution outcome for canary monitoring.
     */
    public void recordCanaryOutcome(boolean isSuccess) {
        if (!isSuccess) {
            int failures = failedCanaryRequests.incrementAndGet();
            int total = totalCanaryRequests.get();

            // Evaluate circuit breaker condition
            if (total >= 10) {
                double errorRate = (double) failures / total;
                if (errorRate > MAX_ALLOWED_ERROR_RATE) {
                    tripCircuitBreaker("Canary error rate exceeded 5%: " + String.format("%.2f%%", errorRate * 100));
                }
            }
        }
    }

    public synchronized void tripCircuitBreaker(String reason) {
        this.circuitTripped = true;
        this.canaryWeightPercentage = 0.0;
        for (var listener : tripListeners) {
            try {
                listener.accept(reason);
            } catch (Exception ignored) {
            }
        }
    }

    public void addTripListener(java.util.function.Consumer<String> listener) {
        this.tripListeners.add(listener);
    }

    public String getStableVersion() {
        return stableVersion;
    }

    public String getCandidateVersion() {
        return candidateVersion;
    }

    public boolean isCircuitTripped() {
        return circuitTripped;
    }

    public double getCanaryWeightPercentage() {
        return canaryWeightPercentage;
    }

    public void setCanaryWeightPercentage(double weight) {
        this.canaryWeightPercentage = weight;
    }
}
