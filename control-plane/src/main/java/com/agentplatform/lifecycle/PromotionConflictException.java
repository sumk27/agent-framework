package com.agentplatform.lifecycle;

/**
 * Thrown when an agent promotion to production is rejected due to concurrent updates (HTTP 409 Conflict).
 */
public class PromotionConflictException extends Exception {

    public PromotionConflictException(String message) {
        super(message);
    }
}
