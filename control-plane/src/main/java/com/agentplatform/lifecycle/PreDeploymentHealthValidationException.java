package com.agentplatform.lifecycle;

/**
 * Thrown when pre-deployment health check validation fails for one or more
 * internal tools or MCP servers.
 */
public class PreDeploymentHealthValidationException extends RuntimeException {

    private final PreDeploymentHealthValidator.HealthValidationReport report;

    public PreDeploymentHealthValidationException(
        String message,
        PreDeploymentHealthValidator.HealthValidationReport report
    ) {
        super(message);
        this.report = report;
    }

    public PreDeploymentHealthValidator.HealthValidationReport report() {
        return report;
    }
}
