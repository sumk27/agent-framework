package com.agentplatform.security.resource;

/**
 * Enumerates all managed resource categories across the platform.
 */
public enum ResourceType {
    // Identity & Groups
    GROUP,

    // MCP & Tooling
    MCP_DEF,
    MCP_INSTANCE,
    MCP_TOOL,
    LOCAL_TOOL,

    // Knowledge & VectorDB
    VECTOR_CLUSTER,
    VECTOR_DB,
    VECTOR_COLLECTION,
    RAG_PIPELINE,

    // Agent & Execution
    AGENT,
    AGENT_BRANCH,
    AGENT_STEP,
    AGENT_RUN,
    APPROVAL_GATE,

    // Models & Lifecycle
    MODEL_CLASS,
    SCHEDULE,
    GITOPS_LOCK,
    SECRET
}
