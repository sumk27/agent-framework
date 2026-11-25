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
}
