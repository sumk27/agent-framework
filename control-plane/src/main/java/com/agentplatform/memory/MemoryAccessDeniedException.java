package com.agentplatform.memory;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Hard-gate security exception thrown when an agent or principal attempts
 * unauthorized access or mutation of private or shared memory.
 */
@ResponseStatus(HttpStatus.FORBIDDEN)
public class MemoryAccessDeniedException extends RuntimeException {

    private final String memoryKey;
    private final String attemptedAction;
    private final String reason;

    public MemoryAccessDeniedException(String memoryKey, String attemptedAction, String reason) {
        super(String.format("Hard Gate Access Denied: Action '%s' on memory key '%s' rejected. %s",
            attemptedAction, memoryKey, reason));
        this.memoryKey = memoryKey;
        this.attemptedAction = attemptedAction;
        this.reason = reason;
    }

    public String memoryKey() {
        return memoryKey;
    }

    public String attemptedAction() {
        return attemptedAction;
    }

    public String reason() {
        return reason;
    }
}
