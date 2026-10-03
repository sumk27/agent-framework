package com.agentplatform.spec.parser;

/**
 * Thrown when an AgentSpec violates structural or semantic constraints.
 */
public class SpecValidationException extends Exception {

    public SpecValidationException(String message) {
        super(message);
    }

    public SpecValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
