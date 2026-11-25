package com.agentplatform.llm.cache;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SlidingWindowCounterTest {

    @Test
    @DisplayName("Should increment and calculate weighted estimate in O(1) memory")
    void testCounterIncrementAndEstimate() {
        SlidingWindowCounter counter = new SlidingWindowCounter(300);

        double est1 = counter.recordAndEstimate();
        assertEquals(1.0, est1, 0.01);

        double est2 = counter.recordAndEstimate();
        assertEquals(2.0, est2, 0.01);

        assertTrue(counter.isBurstActive(2));
    }

    @Test
    @DisplayName("Should return false when below threshold")
    void testBelowThreshold() {
        SlidingWindowCounter counter = new SlidingWindowCounter(300);
        counter.recordAndEstimate();
        assertFalse(counter.isBurstActive(5));
    }

    @Test
    @DisplayName("Should project normalized hourly rate from sliding window")
    void testHourlyRateProjection() {
        // 3600-second (1 hour) window
        SlidingWindowCounter hourCounter = new SlidingWindowCounter(3600);
        hourCounter.recordAndEstimate();
        hourCounter.recordAndEstimate();
        double hourlyRate = hourCounter.recordAndEstimateHourlyRate();
        assertEquals(3.0, hourlyRate, 0.05, "3 calls in a 1-hour window should project ~3 runs/hour");

        // 300-second (5 min) window: 2 calls in 5 minutes = 24 calls/hour
        SlidingWindowCounter fiveMinCounter = new SlidingWindowCounter(300);
        fiveMinCounter.recordAndEstimate();
        double fiveMinRate = fiveMinCounter.recordAndEstimateHourlyRate();
        assertEquals(24.0, fiveMinRate, 0.05, "2 calls in a 5-minute window should project 24 runs/hour");
    }
}
