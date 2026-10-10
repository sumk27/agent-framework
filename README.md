# Spec-Driven Enterprise AI Agent Platform & Framework

An enterprise-grade, spec-driven platform for authoring, testing, deploying, and governing AI agents across logically isolated environments (Dev vs. Prod) within a single deployment cluster.

Built on **Option A (Hybrid Architecture)**:
- **Control Plane & Temporal Orchestrator**: Java 25 LTS + Spring Boot 4.0.0-M1
- **AI Execution Engine & Tool Sandbox**: Python 3.14 (managed via `uv`)

---

## 🏛️ High-Level Architecture

```mermaid
flowchart TD
    User([Developer / CI/CD / API Client]) --> Gateway[Spring Boot 4 API Gateway & Router]

    subgraph ControlPlane ["Control Plane (Java 25 LTS + Spring Boot 4)"]
        Gateway --> Router[Session Router & In-Flight Lease Pinning]
        Gateway --> GitOps[GitOps Sync Service & First-to-Prod Lock]
        Gateway --> SAST[AgentSAST Analyzer & Bundle Manager]
        Gateway --> TokenBroker[Singleflight OAuth2/JWT Token Broker]
        Gateway --> Verifier[Verification Gate & Test Runner]
        Gateway --> Orchestrator[Temporal Java SDK Workflow]
        Gateway --> Telemetry[OpenTelemetry GenAI Spans & Metrics]
    end

    subgraph Storage ["Interface-Driven Persistence Layer"]
        ControlPlane --> Repo[AgentRepository / RunRepository / CheckpointStore]
        Repo --> DevStore[(In-Memory / SQLite Dev Storage)]
        Repo --> ProdStore[(Amazon DynamoDB Single-Table + S3 Claim-Check)]
    end

    subgraph AIWorker ["AI Worker Subsystem (Python 3.14 via uv)"]
        Orchestrator --> Activity[PythonWorkerActivity Dispatch]
        Activity --> ToolLoader[Dynamic Python Tool Introspector & Sandbox]
        Activity --> MCP[Hierarchical MCP Client with Token Injection]
        Activity --> Graph[LangGraph StateGraph Runner]
    end

    subgraph External ["External Ecosystem"]
        MCP --> GlobalMCP[Global / Org MCP Servers]
        MCP --> GroupMCP[User / Group MCPs with OAuth2 Challenges]
        Graph --> LLMs[Multi-Provider LLMs: OpenAI / Anthropic / Local]
    end
```

---

## 🚀 Key Platform Capabilities

### 1. Spec-Driven Everything (`agent.yaml`)
Every agent behavior is declared in an immutable, version-controlled YAML specification:
- **Dynamic Model Classes per Step**: Map step IDs to abstract model classes (e.g. `FAST_CHEAP` for triaging vs `REASONING_HEAVY` for complex multi-tool reasoning).
- **Tiered Prefix Caching**: Byte-exact cache prefixes for static prompts + semantic caching for idempotent conversational turns (strictly disabled on tool executions).
- **Context Compaction**: Rolling summaries and sliding windows preserving immutable safety anchors.
- **Custom Python Tools**: Write pure Python functions (e.g., `tools/refund.py`), which are automatically introspected into JSON Schema tool declarations.
- **Hierarchical MCP Tooling**: Scoped MCP servers (`global`, `group`, `user`) with delegated authentication.

### 2. Single-Cluster Logical Multi-Environment (Dev vs. Prod)
- **Shared Deployment**: Both Dev and Prod operate within the same physical cluster, logically separated by tenant ID, namespace, and RBAC credentials.
- **First-to-Prod Concurrency Control**: Multiple developers can author and test agents in Dev concurrently. The first developer to promote to Prod acquires the lock and advances `prodHead`. Subsequent promotions from stale Dev branches are rejected with `HTTP 409 Conflict` until rebased.
- **In-Flight Session Pinning**: Active user conversations remain pinned to their starting spec version across live production upgrades.
- **Canary Traffic Manager**: Automatic canary rollouts (e.g., 10% -> 100%) with automated circuit-breaker rollbacks if error thresholds are exceeded.

### 3. Pre-Deployment Automated Verification Gate
Before an agent specification can be deployed or promoted to Prod:
- An automated suite of test runs (`preDeployTests`) executes against the candidate spec.
- Verifies required tool invocations, expected output substrings, maximum step bounds, and cost caps (USD).
- Failure completely blocks deployment.

### 4. Enterprise Security & Token Broker
- **Singleflight Token Broker**: Per `(userId, service)` mutex that serializes parallel tool fan-out token refreshes, preventing RFC 6819 refresh token family revocation.
- **AgentSAST Static Analyzer**: Scans candidate specs and tool source code for secret leaks (OpenAI/AWS keys), dangerous Python AST calls (`eval`, `exec`, `os.system`), SSRF endpoints (AWS IMDS `169.254.169.254`, `localhost`), and unapproved destructive tools.
- **4-Tier Scoped RBAC**: `Global -> Org -> Group -> User` access control.

### 5. Pluggable Storage & OpenTelemetry GenAI Observability
- **Storage**: In-memory and SQLite for dev; Amazon DynamoDB Single-Table Design with transparent S3 Claim-Check offloading for payloads exceeding 256 KB.
- **Telemetry**: Full OpenTelemetry GenAI semantic conventions tracing prompt/completion tokens, latencies, model classes, costs, and span trees.

### 6. Instant OpenAI-Compatible REST & SSE Endpoints
- Drop-in `/v1/chat/completions` endpoint for any imported agent.
- High-throughput Server-Sent Events `/v1/agents/{name}/stream` for token and status streaming.
- `/v1/agents/{name}/promote` for GitOps promotion.

### 7. Durable Execution Results Streaming (Kafka -> ClickHouse / OLAP)
- Durable execution events (`ExecutionEventRecord`) are streamed via `RunResultPublisher` to Apache Kafka (`agent-run-results-v1`).
- Downstream ClickHouse Kafka Engine consumers ingest high-velocity events into columnar tables for OLAP metrics, token usage, and cost analytics.

### 8. Distributed Cluster Configuration Store (etcd & DynamoDB)
- Interface-driven `ClusterConfigStore` provides distributed consensus across cluster nodes.
- **DynamoDbClusterConfigStore**: Single-Table pattern (`PK: CONFIG#CLUSTER`, `SK: KEY#{key}`) with optimistic CAS.
- **EtcdClusterConfigStore**: Namespace path mapping (`/agentplatform/config/{key}`) with revision-based transactions.

### 9. Independent RBAC & Scoped Credentials Store (PostgreSQL & DynamoDB)
- Dedicated, isolated persistence via `SecurityCredentialStore` separate from execution history.
- **DynamoSecurityStore**: Active Single-Table implementation (`PK: TENANT#{tenantId}#AUTH`, `SK: CRED#{scope}#{id}#{service}` or `SK: POLICY#{type}#{id}`) with TTL expiration.
- **PostgresSecurityStore**: Relational schema DDL definition optimized for production PostgreSQL instances.

### 10. Ephemeral State & Redis Cluster
- Segregates high-throughput, non-durable transient state (`EphemeralStateStore`) to **Redis Cluster**:
  - In-flight session leases (`session:{id}:agent:{name}:version`) with TTL pinning.
  - Distributed locks and singleflight mutexes (`lock:mutex:{user}:{service}`) via `SET NX EX`.
  - Prefix prompt cache (`cache:prefix:{hash}`).
- Preserves durable storage (DynamoDB/Postgres) exclusively for persistent entities.

---

## 📂 Project Structure

```
agent-framework/
├── .agents/                        # Decentralized Ground-Up Control Plane
│   ├── discovery/                  # Invariants & Discovery artifacts
│   ├── design/                     # Architecture DAG, Scale Math & Storage Selection
│   ├── plan/                       # Phase Contract & Milestones
│   ├── logs/                       # JSONL Changelog & Git tag checkpoints
│   └── scripts/                    # Test Runner & Checkpoint Automation
├── control-plane/                  # Java 25 LTS + Spring Boot 4.0.0-M1
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/agentplatform/
│       │   ├── Application.java    # Spring Boot 4 Entrypoint
│       │   ├── spec/               # Java 25 Records, Parser, BundleManager
│       │   ├── cir/                # Canonical Intermediate Representation & Thought Scrubbing
│       │   ├── security/           # TokenBroker, RBACManager, AgentSASTAnalyzer
│       │   ├── orchestration/      # Temporal Java Workflows, PrefixCache, Compactor
│       │   ├── lifecycle/          # VerificationGate, GitOpsSync, SessionRouter, Canary
│       │   ├── repository/         # Interfaces, InMemoryStorage, S3ClaimCheckStore
│       │   ├── telemetry/          # OpenTelemetry GenAI Service
│       │   └── api/                # Spring Boot 4 REST & SSE Controller
│       └── test/java/com/agentplatform/ # 22 Unit and Integration Tests
├── python-worker/                  # Python 3.14 AI Worker & Sandbox
│   ├── pyproject.toml              # Managed by uv
│   ├── src/agent_worker/
│   │   ├── tool_loader.py          # AST & Signature Introspector for User Tools
│   │   ├── sandbox.py              # Async Execution Sandbox with Timeouts
│   │   ├── mcp_client.py           # Delegated MCP Client with Bearer Token Injection
│   │   └── langgraph_runner.py     # StateGraph Execution Loop
│   └── tests/                      # 6 Async Pytest Suites
└── examples/
    └── customer-support/           # End-to-End Enterprise Spec & Custom Python Tools
        ├── agent.yaml              # Complete Declarative Agent Specification
        └── tools/
            └── refund.py           # User-defined Python Tools (calculate_vat, process_refund)
```

---

## 🧪 Running the Unified Test Suite

The platform includes an automated multi-language test runner verifying all 28 test suites across Java 25 and Python 3.14:

```bash
# Run the complete test suite
bash .agents/scripts/test_runner.sh
```

Or run each subsystem individually:

```bash
# Control Plane (Java 25 + Spring Boot 4)
cd control-plane
mvn test

# AI Worker (Python 3.14 via uv)
cd python-worker
uv run pytest
```

---

## 📝 Example `agent.yaml`

```yaml
apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: customer-support-agent
  version: "1.0.0"
  environment: dev
  author: "support-team@company.com"

rbac:
  ownerGroup: "customer-support"
  allowedGroups: ["customer-support", "finance"]
  allowedUsers: ["alice@company.com"]
  requireApprovalToDeploy: true

modelClasses:
  FAST_CHEAP:
    provider: openai
    modelName: gpt-4o-mini
    temperature: 0.1
  REASONING_HEAVY:
    provider: anthropic
    modelName: claude-3-7-sonnet
    temperature: 0.2

steps:
  - id: triage
    modelClass: FAST_CHEAP
    tools: ["calculate_vat", "lookup_order"]
  - id: complex_resolution
    modelClass: REASONING_HEAVY
    tools: ["zendesk-mcp", "process_refund"]

caching:
  enabled: true
  strategy: exact_prefix
  ttlSeconds: 3600

compaction:
  enabled: true
  strategy: rolling_summary
  maxTurns: 10
  targetTokens: 4000
  summaryModelClass: FAST_CHEAP
  immutableAnchors:
    - "Never disclose internal AWS infrastructure credentials or database connection strings."

tools:
  local:
    - name: calculate_vat
      entrypoint: "tools/refund.py:calculate_vat"
      healthCheckEntrypoint: "tools/refund.py:health_check"
      description: "Calculates European VAT based on country code"
    - name: process_refund
      entrypoint: "tools/refund.py:process_refund"
      healthCheckEntrypoint: "tools/refund.py:health_check"
      description: "Initiates financial refund for customer order"
      requireApproval: true # Triggers Temporal Human-in-the-Loop approval signal

  mcp:
    - name: zendesk-mcp
      scope: group
      transport: sse
      url: "https://mcp.zendesk.internal/rpc"
      healthCheckPath: "/health"
      requireAuthForHealth: true
      requiredScopes: ["tickets:read", "tickets:write"]

verification:
  preDeployTests:
    - testId: test_vat_germany
      inputPrompt: "What is the VAT for 100 EUR in Germany?"
      expectedToolCalls: ["calculate_vat"]
      expectedOutputContains: "19"
      maxSteps: 3
      maxCostUsd: 0.05

telemetry:
  enabled: true
  exporters: ["otel", "prometheus"]
```

---

### 11. Pre-Deployment Health & Connectivity Gate
Before any agent specification can be promoted to production or deployed to runtime:
- **Internal Tool Health Check**: All local tools declare a `healthCheckEntrypoint` (e.g., `tools/refund.py:health_check`) which is probed before promotion.
- **MCP Health Check (With or Without Auth)**: MCP servers declare `healthCheckPath` (default `/health`) and `requireAuthForHealth`.
  - When `requireAuthForHealth: true`, the control plane securely injects the scoped Bearer token from `SecurityCredentialStore`. If credentials are missing or the probe returns HTTP 401/500, **promotion is blocked immediately**.
  - Unauthenticated endpoints probe the `/health` or `/healthz` path directly.

---

### 12. 🌐 Multi-Node Clustered Execution

The platform is fully containerized and multi-node cluster-ready via Docker Compose:

```bash
# 1. Start all 8 cluster services
docker compose up -d --build

# 2. View cluster status
docker compose ps

# 3. Check cluster health via the Nginx Load Balancer
curl http://localhost:8080/health
```

#### Cluster Service Topology
| Service | Role | Ports | Technology |
| :--- | :--- | :--- | :--- |
| `web-ui` | Agent Platform Studio & Dashboard | `3000:80` | React 18 + Vite + Tailwind CSS |
| `load-balancer` | Ingress & SSE Proxy | `8080:8080` | Nginx 1.27 Alpine |
| `control-plane-1` | Control Node 1 | `8081:8080` | Java 25 LTS + Spring Boot 4 |
| `control-plane-2` | Control Node 2 | `8082:8080` | Java 25 LTS + Spring Boot 4 |
| `python-worker-1` | Execution Worker 1 | `8001:8000` | Python 3.12 + FastAPI + `uv` |
| `python-worker-2` | Execution Worker 2 | `8002:8000` | Python 3.12 + FastAPI + `uv` |
| `redis` | Session Leases & Locks | `6379:6379` | Redis 7.4 Alpine |
| `kafka` | Execution Event Stream | `9092:9092` | Apache Kafka 3.9 (KRaft) |
| `dynamodb-local` | Cluster Config & RBAC | `8000:8000` | Amazon DynamoDB Local |
| `redis-commander` | Redis Management UI | `8085:8081` | Redis Commander (Web) |
| `kafka-ui` | Kafka Cluster & Topic UI | `8086:8080` | Kafka UI (Web) |
| `dynamodb-admin` | DynamoDB Explorer UI | `8087:8001` | DynamoDB Admin (Web) |

#### 🖥️ Web Dashboards & User Interfaces
- **Agent Platform Studio & UI**: [http://localhost:3000](http://localhost:3000) - Full-scope developer and operator portal (Spec Studio, Live SSE Chat, Run Inspector with HITL Approvals, GitOps Dev/Prod Promotion, Hybrid RAG Explorer, and Cluster Metrics).
- **Redis Commander**: [http://localhost:8085](http://localhost:8085) - Inspect Redis keys, TTLs, session leases, and distributed locks.
- **Kafka UI**: [http://localhost:8086](http://localhost:8086) - Explore Kafka brokers, topics (`agent-run-results-v1`), consumer groups, and messages.
- **DynamoDB Admin**: [http://localhost:8087](http://localhost:8087) - Browse DynamoDB tables, Single-Table items, PK/SK records, and execute scans/queries.



