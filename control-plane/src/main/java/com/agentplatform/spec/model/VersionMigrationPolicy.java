package com.agentplatform.spec.model;

/**
 * Policy governing how active, in-flight sessions transition when a new AgentSpec version is deployed.
 */
public enum VersionMigrationPolicy {
    /**
     * Drain policy (default and safest): active in-flight sessions continue executing
     * against their originally pinned version until the session naturally completes.
     */
    PIN_TO_OLD,

    /**
     * Fresh start policy: active in-flight sessions discard intermediate turn progress
     * and restart execution on the new version from Step 1 with the original prompt.
     */
    RESTART_WITH_NEW,

    /**
     * Live state transfer policy: in-flight sessions hot-swap to the new version's DAG,
     * maintaining completed step outputs and resuming execution at the compatible step.
     */
    TRANSFER_TO_NEW
}
