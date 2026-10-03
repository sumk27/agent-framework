# Architecture DAG & Pattern Placement Matrix

## 1. Executive Summary & Processing Pipeline

The Agent Framework & Platform is engineered as a **Spec-Driven, Single-Cluster Logical Multi-Environment Platform** with GitOps-native lifecycle management, pluggable hybrid orchestration (LangGraph + Temporal), hierarchical MCP tooling, and OpenTelemetry GenAI observability.

```mermaid
flowchart TD
    subgraph Ingress ["1. Ingress & Lifecycle Control Plane"]
        API["API Gateway (OpenAI /v1/chat, SSE /stream, /runs)"]
        GitOps["GitOps Sync Operator (GitHub Webhook / Poll)"]
        Router["Session & Environment Router (Dev vs Prod, Canary)"]
        TokenBroker["Centralized Token Broker (Singleflight OAuth2/JWT)"]
    end

    subgraph Security ["2. Spec Validation & Security Gate"]
        SpecParser["AgentSpec Parser & Compiler"]
        AgentSAST["AgentSAST Analyzer (Secrets, AST, Injection, SSRF)"]
        EvalGate["Tier-1 Verification Gate (Golden Trajectory Suite)"]
    end

    subgraph Runtime ["3. Hybrid Orchestration Engine"]
        EngineSelect{"Engine Selector (Spec: LangGraph vs Temporal)"}
        LG["LangGraph Engine (Fast-turn Conversational, Streaming)"]
        Temp["Temporal Workflow Engine (Durable, Resilient Multi-Step)"]
        CIR["Canonical Intermediate Representation (CIR) Message Normalizer"]
        ModelRouter["Dynamic Model Class Router (FAST_CHEAP vs REASONING_HEAVY)"]
        PrefixCache["Tiered Prompt Prefix Cache Manager"]
        ContextCompactor["Anchor-Protected Context Compactor"]
    end

    subgraph Harness ["4. Tool & MCP Harness"]
        ToolRegistry["Tool Registry (Local Tools + MCP Clients)"]
        Sandbox["OS Tool Sandbox (Isolated Subprocess / MicroVM)"]
        GlobalMCP["Global MCP Catalog (Curated System)"]
        GroupMCP["Group MCP Catalog (Team Scoped)"]
        UserMCP["User MCP Catalog (Personal Dev)"]
        HITL["Human-in-the-Loop Approval Gate (Signals/Interrupts)"]
    end

    subgraph Persistence ["5. Storage & Telemetry Plane"]
        DDB["Amazon DynamoDB Single-Table (Runtime State, Sessions, Checks)"]
        S3Claim["S3 Claim-Check Storage (>256KB State Snapshots)"]
        OTel["OpenTelemetry GenAI Tracer (Spans, Tokens, Latency)"]
        Prom["Prometheus Metrics & Cost Showback Accounting"]
    end

    %% Flow Connections
    GitOps -->|Sync Specs| SpecParser
    SpecParser --> AgentSAST
    AgentSAST --> EvalGate
    EvalGate -->|Promote to Prod / Deploy Dev| Router

    API --> Router
    Router --> TokenBroker
    Router --> EngineSelect

    EngineSelect -->|runtime: langgraph| LG
    EngineSelect -->|runtime: temporal| Temp

    LG --> CIR
    Temp --> CIR
    CIR --> ContextCompactor
    ContextCompactor --> PrefixCache
    PrefixCache --> ModelRouter

    ModelRouter --> ToolRegistry
    ToolRegistry --> HITL
    HITL --> Sandbox
    Sandbox --> GlobalMCP
    Sandbox --> GroupMCP
    Sandbox --> UserMCP
    TokenBroker -->|Inject User JWT| Sandbox

    LG --> DDB
    Temp --> DDB
    DDB -.->|> 256KB| S3Claim
    LG --> OTel
    Temp --> OTel
    OTel --> Prom
```

---

## 2. Pattern Placement Matrix

| Design Pattern | Package / Module Placement | Responsibility & Invariants |
| :--- | :--- | :--- |
| **Spec-Driven Declarative Engine** | `core/spec` | Single source of truth. Parses, validates, and serializes `AgentSpec` YAML/JSON models. Zero hardcoded agent behaviors. |
| **Bifurcated Quality Gates** | `engine/verifier` | **Tier-1:** Strict deterministic mocked trajectory evals before deploy.<br>**Tier-2:** Statistical SPRT canary evaluation on live shadow traffic. |
| **Canonical Intermediate Representation (CIR)** | `engine/cir` | Normalizes message streams across LLM providers. Strips reasoning tokens when routing to non-reasoning models; normalizes tool schemas. |
| **Centralized Singleflight Token Broker** | `security/token_broker` | Prevents RFC 6819 OAuth2 refresh token family revocation on parallel tool fan-out. Preemptively refreshes tokens 5m prior to expiry. |
| **Tiered Prompt Prefix Cache** | `cache/prompt_cache` | Organizes prompts into deterministic prefix blocks (Tier 1: Invariant Spec $\to$ Tier 2: Metadata $\to$ Tier 3: Volatile Turns) to maximize LLM cache hit rate. |
| **Anchor-Protected Context Compactor** | `engine/compactor` | Compresses older conversation turns into rolling summaries while pinning safety-critical system constraints in an immutable anchor block. |
| **Single-Table DynamoDB + S3 Claim-Check** | `storage/dynamo` | Predictable sub-5ms state persistence at scale. Automatically offloads state snapshots $> 256\text{ KB}$ to S3 with TTL cleanup. |
| **OpenTelemetry GenAI Semantic Spans** | `telemetry/otel` | Non-blocking ring-buffer emitting standardized GenAI spans (model, tokens, cost, latency, tool calls). |
| **Pluggable Orchestration Bridge** | `engine/drivers` | Clean driver abstraction decoupling `AgentSpec` from execution backends (`LangGraphDriver` and `TemporalDriver`). |
| **MicroVM / Subprocess Tool Sandbox** | `harness/sandbox` | Enforces SECCOMP limits, read-only filesystems, and network perimeter boundaries for local tool executions. |

---

## 3. Core Workflow Topology (Turn Execution DAG)

```mermaid
sequenceDiagram
    autonumber
    participant Client as Client Application
    participant Gateway as API Gateway / Router
    participant Engine as Orchestration Engine
    participant Compactor as Context Compactor
    participant Model as LLM Provider
    participant Tools as Tool Harness / MCP
    participant Store as DynamoDB / S3
    participant OTel as Telemetry Collector

    Client->>Gateway: POST /v1/chat/completions (Prompt + SessionId)
    Gateway->>Gateway: Verify Session Lease & Version Pin (v1 vs v2)
    Gateway->>Engine: Dispatch to Runtime (LangGraph/Temporal)
    Engine->>Compactor: Compact Context (Preserve Immutable Anchor)
    Compactor->>Model: Invoke Model Class (Tiered Prefix Cache)
    Model-->>Engine: LLM Response (Tool Call Requested)
    Engine->>Tools: Dispatch Tool Invocation
    Tools->>Gateway: Token Broker (Resolve Scoped User JWT)
    Gateway-->>Tools: Injected Bearer Token
    Tools-->>Engine: Tool Result Payload
    Engine->>Store: Persist Step Checkpoint (Claim-check if >256KB)
    Engine->>OTel: Emit Asynchronous GenAI Spans
    Engine->>Model: Final Generation Turn
    Model-->>Engine: Text Response Complete
    Engine-->>Client: Stream Response / Complete Payload
```
