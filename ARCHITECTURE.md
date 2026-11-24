# 🏛️ Deep System Architecture & Engineering Reference

This document provides a comprehensive technical reference for the **Spec-Driven Enterprise AI Agent Platform**.

---

## 🏗️ High-Level Architecture

```mermaid
flowchart TD
    User([Developer / CI/CD / API Client]) --> Gateway[Spring Boot 4 API Gateway & Router]

    subgraph ControlPlane ["Control Plane (Java 25 LTS + Spring Boot 4)"]
        Gateway --> Router[Session Router & In-Flight Lease Pinning]
        Gateway --> GitOps[GitOps Sync Service & First-to-Prod Lock]
        Gateway --> SAST[AgentSAST Analyzer & Bundle Manager]
        Gateway --> TokenBroker[Singleflight OAuth2/JWT Token Broker]
        Gateway --> CodeEngine[CodeModeExecutionEngine & Self-Healing Loop]
        Gateway --> RAGEngine[HybridRAGSearchEngine & Chunk ACLs]
        Gateway --> Orchestrator[Temporal Java SDK Workflow]
        Gateway --> Telemetry[OpenTelemetry GenAI Spans & Metrics]
    end

    subgraph Storage ["Interface-Driven Persistence Layer"]
        ControlPlane --> Repo[AgentRepository / RunRepository / CheckpointStore]
        Repo --> DevStore[(In-Memory / SQLite Dev Storage)]
        Repo --> ProdStore[(Amazon DynamoDB Single-Table + S3 Claim-Check)]
        Repo --> RedisStore[(Redis Cluster: Ephemeral State & Cache)]
        Repo --> VectorStore[(Qdrant: Dense Vector Embeddings)]
    end

    subgraph AIWorker ["AI Worker Subsystem (Python 3.14 via uv)"]
        ControlPlane --> Activity[RemoteWorkerClient RPC Dispatch]
        Activity --> CodeValidator[CodeModeValidator: AST Gate < 2ms]
        Activity --> MCPBridge[MCPBridge: mcp.* Python Object & Journal]
        Activity --> ToolLoader[Dynamic Tool Introspector & Sandbox]
        Activity --> MCP[Hierarchical MCP Client with Token Injection]
    end

    subgraph External ["External Ecosystem"]
        MCP --> GlobalMCP[Global / Org MCP Servers]
        MCP --> GroupMCP[User / Group MCPs with OAuth2 Challenges]
        ControlPlane --> Ollama[Local Ollama / vLLM / In-House GPUs]
        ControlPlane --> CloudLLM[Cloud LLMs: OpenAI / Anthropic / Gemini]
    end
```

---

## 🏛️ Core Architectural Subsystems

### 1. Code Mode on top of MCP
- **Progressive Disclosure**: Transforms extensive tool JSON schemas into compact, typed Python SDK stubs (`McpSdkGenerator`), cutting system prompt token overhead by up to 98%.
- **Pre-Flight AST Gate (`CodeModeValidator`)**: Analyzes candidate Python code in $< 2\text{ms}$ before execution. Flags syntax errors, prohibits dangerous imports (`os`, `sys`, `subprocess`), bans destructive built-ins (`eval`, `exec`), and prevents dunder traversal.
- **Journaled Execution Memoization (`MCPBridge`)**: Captures tool execution results in an immutable sequence. Sensitive tools trigger `ApprovalInterruption` returning `WAITING_APPROVAL`. On resumption with approved credentials, completed calls are memoized and returned without re-execution.
- **Crash Frame Local Variable Extraction**: When a runtime exception occurs, the worker inspects the traceback frame and extracts local variable values, feeding them directly into the self-healing loop.

### 2. Hybrid RAG (Dense Vector + BM25 Lexical)
- **Reciprocal Rank Fusion (RRF)**: Merges dense vector embeddings from Qdrant with BM25 lexical keyword scores.
- **Semantic Paragraph Chunking**: Respects paragraph boundaries and document structure rather than naive fixed token splits.
- **Document & Chunk ACLs**: Every indexed chunk carries structured group, tenant, and role permissions, filtered at query time to prevent unauthorized data exposure.

### 3. Single-Cluster Multi-Environment & First-to-Prod Lock
- **Shared Physical Cluster**: Dev and Prod operate within the same cluster, logically separated by tenant ID, namespace, and RBAC credentials.
- **First-to-Prod Concurrency Control**: Multiple developers can author and test agents concurrently on separate branches. The first promotion advances `prodHead`. Competing branches based on older heads are rejected with `HTTP 409 Conflict` until rebased.
- **In-Flight Session Pinning**: Active user conversations remain pinned to their starting spec version across live production upgrades.

### 4. Distributed Persistence & Observability
- **DynamoDB Single-Table**: High-throughput storage with transparent S3 Claim-Check offloading for payloads exceeding 256 KB.
- **Kafka to ClickHouse OLAP Streaming**: Execution event records (`ExecutionEventRecord`) stream to Kafka (`agent-run-results-v1`) and ingest into ClickHouse for real-time cost, latency, and token analytics.
- **OpenTelemetry GenAI**: Full semantic conventions tracing prompt/completion tokens, model classes, latencies, and tool invocation spans.
