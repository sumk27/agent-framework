package com.agentplatform.llm.cache;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * High-performance, O(1) Sliding Window Counter.
 * Replaces O(N) timestamp logs with constant-memory (~32 bytes) weighted approximation.
 */
public class SlidingWindowCounter {

    private final int windowSeconds;
    private volatile long currentBucketId;
    private final AtomicInteger currentCount = new AtomicInteger(0);
    private final AtomicInteger previousCount = new AtomicInteger(0);

    public SlidingWindowCounter(int windowSeconds) {
        this.windowSeconds = windowSeconds > 0 ? windowSeconds : 300;
        this.currentBucketId = System.currentTimeMillis() / (this.windowSeconds * 1000L);
    }

    /**
     * Atomically records a run and computes the rolling weighted request count in O(1) time and memory.
     */
    public double recordAndEstimate() {
        long nowMillis = System.currentTimeMillis();
        long bucketId = nowMillis / (windowSeconds * 1000L);

        // Slide window if bucket rolled over
        if (bucketId > currentBucketId) {
            synchronized (this) {
                if (bucketId > currentBucketId) {
                    long diff = bucketId - currentBucketId;
                    if (diff == 1L) {
                        previousCount.set(currentCount.get());
                    } else {
                        previousCount.set(0);
                    }
                    currentCount.set(0);
                    currentBucketId = bucketId;
                }
            }
        }

        int curr = currentCount.incrementAndGet();
        int prev = previousCount.get();

        // Calculate weighted overlap factor
        long timeIntoCurrentBucket = (nowMillis % (windowSeconds * 1000L)) / 1000L;
        double prevWeight = Math.max(0.0, 1.0 - ((double) timeIntoCurrentBucket / windowSeconds));

        return curr + (prev * prevWeight);
    }

    /**
     * Records a run and projects the normalized hourly request rate.
     */
    public double recordAndEstimateHourlyRate() {
        double currentWindowRate = recordAndEstimate();
        return currentWindowRate * (3600.0 / windowSeconds);
    }

    public boolean isBurstActive(int threshold) {
        return recordAndEstimate() >= threshold;
    }

    public int windowSeconds() {
        return windowSeconds;
    }
}
