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

### 5. Cross-Run Shared & Private Memory System
- **Two-Level Key Hierarchies (`<ownerGroup>/<topic>`)**: Eliminates naming collisions across departments and provides instant, self-documenting ownership boundaries.
- **Zero-Claim Private Memory**: Every agent automatically receives its private memory partition (`agent:{tenant}:{name}:private`) isolated from all other agents.
- **Cross-Group Shared Blackboards**: Owners declare `allowedGroups`, `writeAccess` (`owner_only` | `allowed_groups`), and `publicFields` data masking. Outside groups claim memory via `READ_ONLY` claims.
- **Multi-Layer Hard-Gate Security**:
  - *Gate 1 (Control Plane)*: Validates caller group against `allowedGroups`. Rejects unauthorized claims with HTTP 403 Forbidden.
  - *Gate 2 (Field Stripping)*: Non-public attributes (passwords, tokens) are stripped before sending state to reader agents.
  - *Gate 3 (Worker Isolation)*: Python workers have zero database credentials. Only pre-approved keys are mounted (unclaimed keys raise `KeyError`).
  - *Gate 4 (ReadOnlyDict)*: Mutations on `READ_ONLY` shared memory raise `PermissionError` in-process.
  - *Gate 5 (Process Hygiene)*: The worker `finally:` block triggers `safe_globals.clear()` and `gc.collect()` to guarantee zero memory leakage between runs.
- **Airflow-Style Time Intervals**: Runtime injection of `context.interval.start` and `.end` ensures continuous cron execution without rigid schema definitions.
- **Team Governance (`.github/CODEOWNERS`)**: Project specs are partitioned by team (`agents/<team>/`) with branch protection rules enforcing code review by designated Code Owners before PR merges.

## 6. GitOps Promotion Lifecycle: Retool-Style Multi-Dev & Maker-Checker Flow

### Retool-Style Multi-Dev Branch Isolation
To prevent concurrent developers from clobbering each other's agent prompts, tools, or memory configs (the "shared whiteboard" hazard), the platform models development as isolated branches:
- **Feature Branches**: Every engineer works in a dedicated branch namespace stored in Redis/ClusterConfigStore under `dev_branch:{agentName}:{branchName}` (e.g. `dev_branch:sre-incident-lead:alice-latency-opt`).
- **Runtime Sandboxing**: Dev runs execute against the developer's specific branch specification without affecting production or other team members.
- **First-to-Prod CAS Lock**: Promotions enforce strict base-version fast-forward validation (`devSpec.metadata().baseVersion() == currentProd.currentVersion()`). If a teammate promotes first, subsequent promotions are rejected with HTTP 409 Conflict, requiring the developer to rebase and re-verify.

### Enterprise Four-Eyes (Maker-Checker) Governance
When an agent specification declares `spec.rbac.requireApprovalToDeploy: true`:
- **Maker Phase**:
  - The developer clicks "Promote Candidate to Prod" or calls `POST /v1/agents/{name}/promote`.
  - The control plane validates candidate health, runs verification tests, computes the unified spec diff against production, and creates a `PromotionRequest` in `PENDING_APPROVAL` status (HTTP 202 Accepted).
  - Live production traffic and `prodHead` are **not** updated.
- **Checker Phase (Hard Gate Enforcement)**:
  - **Separation of Duties**: `checkerId != makerId`. A developer cannot approve their own promotion request (returns HTTP 403 Forbidden).
  - **Code Owner / Admin Authority**: The checker must belong to the spec's `ownerGroup` (aligned with `.github/CODEOWNERS`) or have the `platform-admin` role.
  - Upon Checker approval (`POST /v1/agents/{name}/promotions/{id}/approve`), the control plane atomically advances `prodHead`, offloads the release snapshot to S3/Kafka/ClickHouse, and begins canary traffic allocation.
  - Reviewers can also reject with a reason via `POST /v1/agents/{name}/promotions/{id}/reject`.

## 7. Config-Driven Enterprise Notification Subsystem (Pluggable Implementor SPI)

Enterprise agent deployments require declarative, config-driven event dispatching to alert humans when intervention is necessary. Rather than coupling to any single vendor, the platform uses a pluggable **Implementor Provider SPI** (`NotificationChannelProvider`):

- **Pluggable Implementor Providers**:
  - **Microsoft Teams (`TEAMS`)**: Formats Microsoft Teams Adaptive Cards (version 1.4) featuring fact sets (Agent, Branch, Version, Initiator, Team), formatted Markdown summary, and interactive `Action.OpenUrl` buttons to review and sign off.
  - **Slack (`SLACK`)**: Formats rich Slack Block Kit cards with interactive review links, author tags, and diff indicators.
  - **Enterprise Email (`EMAIL`)**: Dispatches responsive HTML emails (with inline CSS and corporate formatting) and plaintext fallbacks to HTTP Email Gateways (SendGrid, AWS SES, Mailgun, internal enterprise mail services) or direct team mailboxes.
  - **Generic Webhooks (`WEBHOOK`)**: Delivers structured JSON audit payloads to arbitrary enterprise HTTP endpoints with custom headers (Bearer tokens, HMAC signatures).
  - **PagerDuty (`PAGERDUTY`)**: Sends high-severity incidents to PagerDuty Events API v2 for on-call escalation.
  - **Custom Implementors (`CUSTOM`)**: Developers can plug in any custom channel provider (Discord, Telegram, internal SMS/message bus) simply by implementing `NotificationChannelProvider` and registering it with the platform.

- **Hierarchical Channel Resolution**:
  1. *Tier 1 (Explicit Agent Spec)*: If an agent declares `spec.notifications.channels: ["sre-teams", "sre-email"]`, notifications route directly to those registered channels.
  2. *Tier 2 (Team Default Channel)*: If no channels are declared, notifications route to the team's designated default channel matching `spec.rbac.ownerGroup` (e.g. SRE team's Microsoft Teams webhook or email list).
  3. *Tier 3 (Platform Default Channel)*: If no team default exists, notifications fall back to the platform-wide channel (`platform-default-webhook`), guaranteeing no alert is ever dropped.

- **Enterprise Event Types**:
  - `PROMOTION_REQUESTED`: Dispatches a formatted card to Code Owners with author, candidate version, branch, and deep link to review diff and sign off.
  - `PROMOTION_APPROVED` / `PROMOTION_REJECTED`: Dispatches confirmation with reviewer identity and role.
  - `HITL_APPROVAL_REQUIRED`: Intercepts sensitive tools (`ASK_APPROVAL`) and alerts human operators.
  - `RUN_FAILED` & `CANARY_TRIPPED`: Alerts on-call engineering.

- **Non-blocking Asynchronous Dispatch**:
  - Outbound alerts run on Java 25 `HttpClient` using `CompletableFuture.supplyAsync()` with a 5-second timeout, ensuring external network jitter or third-party API outages never degrade agent runtime throughput.

---

## 8. Zero-Trust Enterprise Secret Management & Envelope Encryption Subsystem

To eliminate credential leakage and replace insecure process environment variable reads, the platform implements a zero-trust Secret Management architecture:

- **Universal Secret Reference Scheme (`SecretUri`)**:
  - `vault://<path>#<key>`: Resolves secret fields directly from HashiCorp Vault KV v1/v2 engines.
  - `aws-sm://<secret-id>#<key>`: Resolves credentials from AWS Secrets Manager.
  - `env://<VARIABLE_NAME>`: Explicit development environment variable resolver with forbidden blacklist protection (guards `PATH`, `JAVA_HOME`, `SHELL`, etc.).
  - Bare Identifier (`ref`): Fallback resolution checking `SecurityCredentialStore` then environment.

- **Pluggable `SecretProvider` SPI & In-Memory TTL Caching**:
  - Decoupled `SecretProvider` implementations for HashiCorp Vault, AWS Secrets Manager, and OS environments.
  - `SecretManager` caches resolved secrets with configurable TTL (default: 5 minutes) to avoid adding remote API latency to LLM generations or tool invocations.
  - Access Audit Logging: Emits `[SECRET AUDIT]` events tracking caller tenant, protocol, and path without logging the sensitive secret value.

- **NIST SP 800-38D AES-256-GCM Envelope Encryption (`KmsEnvelopeEncryptor`)**:
  - All credentials stored in `SecurityCredentialStore` (DynamoDB Single-Table, PostgreSQL) are encrypted at rest using AES-256-GCM authenticated encryption.
  - Generates a unique 96-bit (12-byte) random initialization vector (IV) per secret.
  - Binds the 128-bit authentication tag to the `tenantId` via Additional Authenticated Data (AAD), mathematically preventing cross-tenant ciphertext swapping or tampering.
  - Prefix format: `enc:v1:<base64(iv + ciphertext + tag)>` with transparent zero-downtime migration for legacy plaintext records.

---

## 9. Tool Sandboxing & Process Isolation Subsystem

To protect compute nodes from Server-Side Request Forgery (SSRF), cloud metadata exfiltration, fork bombs, and credential leakage during local tool and Code-Mode execution:

- **Network Egress Firewall (`NetworkSandboxGuard`)**:
  - Intercepts low-level POSIX and Python `socket.connect` / `socket.connect_ex` syscalls.
  - **Cloud Metadata & Private Network Isolation**: Blocks outbound connections to link-local metadata endpoints (`169.254.0.0/16` for AWS, GCP, Azure), loopback (`127.0.0.0/8`, `::1/128`), and RFC 1918 private subnets (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `100.64.0.0/10`).
  - **DNS Rebinding Protection**: Resolves domain names prior to socket binding and rejects any domain resolving to private or metadata addresses.
  - **Whitelist Enforcement**: In `RESTRICTED` mode, tools can only communicate with explicitly declared `allowed_hosts`.

- **Environment Sanitization & Ephemeral Credential Injection (`EnvironmentSanitizer`)**:
  - Strips host infrastructure credentials matching sensitive prefixes (`AWS_`, `VAULT_`, `REDIS_`, `KAFKA_`, `PLATFORM_`, `TEMPORAL_`) and suffixes (`_KEY`, `_SECRET`, `_PASSWORD`, `_TOKEN`, `_DSN`, `_AUTH`).
  - Protects standard OS variables (`PATH`, `PYTHONPATH`, `LANG`).
  - Injects scoped ephemeral secrets directly into the tool runtime context without persisting them in process environment.

- **POSIX Resource Governance (`ResourceGovernor`)**:
  - Enforces CPU execution time limits (`RLIMIT_CPU`) and file generation ceilings (`RLIMIT_FSIZE` capped at 50MB) via `preexec_fn` during subprocess test runs and tool execution.
  - Platform-adaptive memory governance preventing virtual memory exhaustion attacks while maintaining macOS and Linux cross-platform stability.

---

## 10. Autonomous Hierarchical Prompt Caching & Context Compaction Subsystem

To optimize latency (up to 80% reduction) and cost (up to 90% savings) while preventing context overflow and "Telephone Game" constraint erosion:

- **Hierarchical 3-Tier Rule Cascade (`PromptCacheRuleResolver`)**:
  - `GlobalDefault` $\oplus$ `ProviderDefaults[provider]` $\oplus$ `ModelOverrides[model]`.
  - Maps model-specific token minimums (e.g. 1024 for Claude Sonnet / OpenAI, 2048 for Claude Opus, 32768 for Gemini Pro), ephemeral TTLs, header schemas, and read discount multipliers.
  - 100% config-driven via `application.yml` and Kubernetes ConfigMaps—zero code deployments needed when LLM providers update prices or token floors.

- **Autonomous Economic Strategies & Provider TTL Modes (`CacheStrategy` & `TtlMode`)**:
  - `WRITE_PENALTY_AVERSION` (Anthropic Claude): Gated on active sessions or burst threshold ($\ge 2$ runs/5m) to prevent paying Anthropic's +25% cache write surcharge on cold runs. Uses `TtlMode.FIXED_ROLLING` (strictly 300s rolling, rejecting custom TTL parameters in API).
  - `GREEDY_ZERO_RISK` (OpenAI GPT-4o & DeepSeek): Because OpenAI and DeepSeek charge 0% write surcharge and $0 storage fee, caching attaches immediately on call #1 when above token floor (1024 / 64 tokens) with `TtlMode.IMPLICIT_SERVER` (automatic server-side LRU).
  - `STORAGE_BREAK_EVEN` (Google Gemini 1.5 Pro / Flash): Evaluates hourly storage fees ($4.50/M tokens/hr for Pro, $1.00/M for Flash) against read discount savings ($0.9375/M savings on Pro). Automatically calculates break-even frequency ($K = 4.8\text{ runs/hr}$ for Pro) and attaches `TtlMode.EXPLICIT_LEASE` with `"ttl": "3600s"` only when traffic volume offsets ongoing storage fees.
  - `UNSUPPORTED` (Local / Ollama): Gracefully suppresses caching headers for local models.

- **O(1) Sliding-Window Counter & Cache Governor (`CacheGovernor`)**:
  - Replaces memory-heavy $O(N)$ sorted-set logs with constant-space (~32 bytes) weighted approximation rate counting.
  - Auto-couples window duration to the provider model's physical TTL (300s for Anthropic, 600s for OpenAI, 3600s for Gemini) and projects normalized hourly request rates (`recordAndEstimateHourlyRate()`).

- **Deterministic Prefix Stability & Canonical Tool Ordering**:
  - Enforces alphabetical canonical sorting of tool schemas by `name` before JSON serialization, preventing cache invalidation from Java `HashMap` nondeterminism.
  - Binds Breakpoint #1 to immutable system instructions and Breakpoint #2 to the final tool in the catalog. Dynamic session variables are partitioned into user context preambles.

- **Anchor-Protected Context Compactor (`ContextCompactor`)**:
  - Automatically compacts conversation turns when history exceeds `maxTurns` or token budgets.
  - Preserves `immutableAnchors` declared in `CompactionConfig` in an untouchable system block outside summarization.
  - Provides a fail-safe rule-based extractive fallback if summarizer models time out.
  - Automatically prunes bulky historical tool payloads (>2048 chars) with head/tail line offsets and `read_scratch` paging.

- **FinOps & OpenTelemetry Observability**:
  - `LLMResponse` and `GenAISpan` capture `cachedPromptTokens` and `cacheHitRatio`.
  - Provider-accurate cost accounting applying the exact 90% prompt cache discount.

---

## 11. High-Performance Tool Calling & Constrained Execution Subsystem

To deliver high-throughput, deterministic, and transparent tool calling across heterogeneous LLM providers:

- **Spec-Driven Tool Choice & Native Wire Translation (`tool_choice`)**:
  - Declaratively configurable in `StepDef` (`toolChoice` and `parallelToolCalls`).
  - Supports `"auto"`, `"required"`, `"none"`, and **named tool binding** (e.g. `toolChoice: "extract_invoice"`).
  - Automatically translates to provider-specific wire schemas:
    - **OpenAI**: `"tool_choice": "auto" | "required" | "none" | {"type": "function", "function": {"name": "..."}}`
    - **Anthropic Claude**: `"tool_choice": {"type": "auto"} | {"type": "any"} | {"type": "none"} | {"type": "tool", "name": "..."}`
    - **Google Gemini**: `tool_config: { function_calling_config: { mode: "AUTO" | "ANY" | "NONE", allowed_function_names: [...] } }`

- **Concurrent Virtual-Thread Tool Dispatching**:
  - When the LLM issues multiple parallel tool calls in a single turn, executes them concurrently using **Java 25 Virtual Threads** (`Executors.newVirtualThreadPerTaskExecutor()`).
  - Drops multi-tool execution latency from $\sum t_i$ to $\max(t_i)$ (60–80% faster execution for multi-query workflows).

- **Real-Time Streaming Tool Progress over SSE**:
  - Emits real-time structured execution cards into SSE client streams:
    - `⚙️ [tool_start]` with invocation arguments
    - `⏳ [tool_progress]` elapsed execution heartbeats
    - `✅ [tool_complete]` or `❌ [tool_error]` with exact execution latency in milliseconds.
  - Eliminates "black box" UI freezes during long-running tool runs.

- **Self-Healing Structured Error Contracts**:
  - Converts tool exceptions and database timeouts into standardized self-healing JSON payloads:
    `{"status": "error", "error_code": "TOOL_EXECUTION_FAILURE", "tool": "...", "message": "...", "recoverable": true, "hint": "..."}`
  - Empowers the LLM to self-correct its parameters on turn 2 rather than failing or hallucinating.

---

## 12. Guarded Feedback Loops & Dynamic Step Orchestration

To support resilient generator $\leftrightarrow$ critic feedback loops while preventing runaway token consumption:

- **Per-Step Loop Guards (`maxRetries` & `onExceeded`)**:
  - Configurable in `StepDef` on cyclic transitions (e.g. `write_code` $\to$ `review_code` $\to$ `write_code`).
  - `maxRetries`: Specifies the maximum number of times a cyclic branch route can be triggered.
  - `onExceeded`: Deterministic fallback destination when the retry ceiling is reached (e.g. `escalate_to_human`, fallback recovery step, or `END`).
  - If `onExceeded` is omitted, the workflow fails fast with a descriptive error message rather than burning through the global execution limit.
- **Architectural State Isolation**:
  - Complex data loops and multi-state branches are isolated via **Child Workflows / Subagents**, keeping Temporal workflow histories compact, preventing partial-failure clobbering, and avoiding signal collisions on Human-in-the-Loop approvals.

---

## 13. Enterprise Subagents, Child Workflows & Shared Memory Mounts

To support complex multi-department workflows without monolithic agent bloat or context window contamination:

- **Temporal Child Workflow Execution (`subagent`)**:
  - A DAG step can delegate execution to a specialized subagent via `subagent: <target-agent>`.
  - Spawns an isolated Temporal Child Workflow with its own distinct `AgentSpec`, dedicated system prompt, restricted tool whitelist, model tier (e.g. `FAST_CHEAP` for extraction vs. `REASONING_FLAGSHIP` for the parent), and independent Temporal event history.
  - Context isolation: Only the subagent's final output summary is returned to the parent; intermediate turns (e.g., 20 reasoning turns, 50k tokens) do not contaminate the parent's context window.

- **Configurable Recursion Depth & Call-Stack Cycle Breakers**:
  - `subagents.maxDepth`: Configurable ceiling (default `3`, configurable in `AgentSpec`). Prevents runaway recursive subagent chains ($A \to B \to C \to \dots$).
  - Call-stack cycle detector: Propagates `callStack: ["parent-agent", "billing-agent"]` across child workflow stubs. Blocks cyclic invocations ($A \to B \to A$) with `SUBAGENT_CYCLE_DETECTED`.
  - RBAC subagent whitelist: Enforces `allowedSubagents` in `AgentSpec` to prevent unauthorized cross-agent delegation.

- **Cross-Agent Shared Memory Mounts (`sharedMemoryMount`)**:
  - Integrates directly with `AgentMemoryStore` (Redis blackboard) and `MemoryRBACService`.
  - Steps declare `sharedMemoryMount: "case-file/{{ context.runId }}"` to mount shared domain blackboards (the "Case File" pattern).
  - Subagents in Python Code Mode automatically access `memory.shared["case-file/..."]` with group-level isolation and immutable `ReadOnlyDict` guarantees.
  - Every update logs an immutable snapshot tagged with `updatedByRunId = childRunId` for SOC2/GDPR compliance auditing.

- **Step-Level Failure Fallbacks (`onError`) & Error Context Propagation**:
  - If a subagent, direct tool, or model step fails after exhausting `maxRetries`, execution transitions to a designated error handling step (`onError: <fallback-step>`) rather than fatally crashing the entire workflow.
  - Automatically records `steps.<stepId>.status = "FAILED"` and `steps.<stepId>.error = "<error-details>"` in `StateTree`.
  - Feeds error context into the prompt of the fallback step (`[Step <stepId> Error]: <error-details>`), allowing self-healing recovery or human notification.

- **Configurable Step Execution History (`historyMode`)**:
  - When steps are executed multiple times (via loops or retries):
    - `historyMode: "latest"` (default): `steps.<stepId>.output` returns the latest execution output, while `iterations` preserves an audit array of all previous attempts.
    - `historyMode: "append"`: `steps.<stepId>.output` accumulates all outputs into a chronological list.

---

## 14. Time-Travel Replay & Checkpoint Forking ("Rewind & Branch")

In enterprise agent workflows spanning multiple steps (e.g. data fetching, categorization, calculation, synthesis, approval), restarting an execution from Step 1 on failure or prompt adjustment is prohibitively expensive (wasting tokens, incurring redundant API latency, and introducing non-deterministic drift).

The platform implements **Time-Travel Replay & Checkpoint Forking ("Rewind & Branch")**:

- **Continuous Step Checkpointing**:
  - Every step transition (model reasoning, direct tool invocation, or child subagent) automatically snapshots the workflow state tree into the persistent `CheckpointStore`.
  - Captures `stepNumber`, `nodeName`, and `stateSnapshotJson` (containing all historical step outputs, context variables, and execution iteration counts).

- **Checkpoint Inspection APIs**:
  - `GET /v1/runs/{id}/checkpoints`: Returns full chronological checkpoints for any run.
  - `GET /v1/runs/{id}/checkpoints/{stepNumber}`: Returns the exact state snapshot at a specific step.

- **Checkpoint Forking (`POST /v1/runs/{id}/fork`)**:
  - Creates an isolated child run forked from any checkpoint without re-running prior steps.
  - **`RETRY_STEP` Mode**: Prunes the target step's historical output from the snapshot, binds the state to the new forked run, and re-executes the target step with prompt or parameter overrides (e.g., retrying step 4 with higher temperature or extra instructions).
  - **`RESUME_NEXT` Mode**: Preserves the target step's output and begins execution at the successor DAG step.
  - **Deterministic State Re-hydration**: `StateTree.fromSnapshot()` re-hydrates all prior variables so templated expressions (`{{steps.step_1.output.id}}`) resolve immediately without incurring LLM token costs or external API calls for steps 1..3.
  - **Full Provenance & Audit Trail**: The forked run documents `parentRunId`, `startStepId`, and `forkMode` in its initial `fork_ingress` checkpoint and Kafka result events.







