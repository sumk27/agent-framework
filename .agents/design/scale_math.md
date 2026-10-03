# First-Principles Capacity Sizing, Throughput Modeling, Latency Budget, and DynamoDB Sizing

**Target Specification Document:** `.agents/design/scale_math.md`  
**Architect:** Principal Systems Architect (Scale & Distributed Systems)  
**Scope:** Agent Framework & Platform (Hybrid LangGraph + Temporal, Dev/Prod dual environments, Pluggable Storage, MCP Harness, OTel GenAI Telemetry)

---

## 1. Executive Summary & Architecture Baseline

The Agent Framework & Platform is engineered to deliver a dual execution runtime:
1. **LangGraph Engine:** Lightweight, low-overhead in-memory/in-process conversational execution graph optimized for sub-second, multi-turn dialogue and rapid tool-calling loops.
2. **Temporal Engine:** Distributed durable orchestration engine for long-lived, fault-tolerant, asynchronous multi-step autonomous workflows (research agents, multi-agent code generation, human-in-the-loop approvals).

```
                            ┌────────────────────────────────────────┐
                            │          Client Applications           │
                            └───────────────────┬────────────────────┘
                                                │ HTTPS / WSS / gRPC
                                                ▼
                            ┌────────────────────────────────────────┐
                            │    API Gateway & Auth / Rate Limiter   │
                            └───────────────────┬────────────────────┘
                                                │
                                                ▼
                            ┌────────────────────────────────────────┐
                            │     Spec Cache / Execution Router      │
                            └─────────┬────────────────────┬─────────┘
                                      │                    │
              Fast-turn Conversational│                    │ Long-running Durable
              (< 10s, low latency)    │                    │ (> 10s, fault-tolerant)
                                      ▼                    ▼
                           ┌────────────────────┐ ┌───────────────────┐
                           │  LangGraph Engine  │ │  Temporal Engine  │
                           └─────────┬──────────┘ └─────────┬─────────┘
                                     │                      │
             ┌───────────────────────┼──────────────────────┼───────────────────────┐
             │                       │                      │                       │
             ▼                       ▼                      ▼                       ▼
    ┌─────────────────┐    ┌──────────────────┐   ┌───────────────────┐   ┌─────────────────┐
    │ LLM Gateway     │    │ Tool / MCP       │   │ Pluggable State   │   │ Telemetry       │
    │ (Prompt Cache,  │    │ Harness          │   │ Store             │   │ Pipeline        │
    │  Failover/Pool) │    │ (stdio/SSE/HTTP) │   │ (SQLite / Dynamo) │   │ (OTel/Langfuse) │
    └─────────────────┘    └──────────────────┘   └───────────────────┘   └─────────────────┘
```

### Environment Isolation Model
- **Dev Mode:** Developer workstations & staging environments running local SQLite (`agent_dev.db`) or in-memory state stores. Execution uses local mocks for LLMs and tools, eliminating cloud infrastructure costs and external latency.
- **Prod Mode:** High-concurrency, multi-tenant cluster backed by Amazon DynamoDB (Single-Table Design) for millisecond state retrieval/checkpointing, Redis for L1 spec caching, and distributed MCP tool executors.

---

## 2. Target Throughput Modeling (Dev vs. Prod)

### 2.1 Workload Classification & Profiles

| Workload Attribute | Conversational Agent (LangGraph) | Durable Autonomous Workflow (Temporal) | Dev / Playground Runs |
| :--- | :--- | :--- | :--- |
| **Execution Archetype** | Synchronous streaming / fast-turn | Asynchronous DAG workflow | Interactive debugging & test runs |
| **Turn / Step Count** | 1 to 5 steps per run (avg: 3) | 10 to 50 steps per run (avg: 20) | 1 to 3 steps per run |
| **Tool Calls / Step** | 1 to 2 calls | 2 to 5 calls | 0 to 1 call (often mocked) |
| **Run Duration** | 1.5s – 8.0s | 30s – 4 hours | 100ms – 2.0s |
| **Engine State I/O** | Ephemeral step checkpoints | Durable Temporal History + Event Store | In-memory / ephemeral file |

---

### 2.2 Dev Mode Throughput Capacity

- **User Base:** 100 active internal developers and CI/CD automated pipeline runners.
- **Concurrency:** Peak 20 concurrent agent test sessions.
- **Request Profile:** Average run duration of 1.2s with mock LLMs and mock tools.
- **Target Ingress QPS:**
  $$\text{QPS}_{\text{dev, peak}} = 25 \text{ to } 50 \text{ req/sec}$$
- **Internal State I/O:** Absorbed completely by in-process memory or local SQLite WAL mode (~500–1,000 IOPS on NVMe; zero cloud consumption).

---

### 2.3 Prod Mode Peak Throughput Calculations

The platform is sized for an enterprise baseline of **50,000 Daily Active Users (DAU)** generating **500,000 agent sessions/day**, with headroom for enterprise peak-traffic bursts (peak factor = 4.5x).

#### Sustained Ingress (Average Load):
$$\text{Average Runs/Sec} = \frac{500,000 \text{ runs}}{86,400 \text{ sec}} \approx 5.8 \text{ runs/sec sustained platform baseline}$$

To support enterprise multi-tenant scale (e.g., customer support spikes, scheduled batch autonomous agents, market-open bursts), we size for:
- **Baseline Enterprise Sustained Load:** $200 \text{ runs/sec}$ ($17.28\text{M runs/day}$).
- **Peak Enterprise Load (5x Multiplier):** $1,000 \text{ runs/sec}$.

#### Breakdown by Execution Engine at Peak ($1,000 \text{ runs/sec}$):
1. **LangGraph (Fast-turn Conversational):** $85\% \implies 850 \text{ runs/sec}$.
   - Average steps/run: $3.0$ steps.
   - Internal step execution rate: $850 \times 3.0 = 2,550 \text{ steps/sec}$.
2. **Temporal (Durable Workflows):** $15\% \implies 150 \text{ workflow starts/sec}$.
   - Workflows execute across longer windows (30s – 15m), generating sustained activity dispatch:
   - Active workflow step execution rate at peak: $\approx 950 \text{ activity steps/sec}$.
3. **Total Step Execution Rate (Internal State Transitions):**
   $$\text{Total Step QPS}_{\text{peak}} = 2,550 + 950 = 3,500 \text{ steps/sec}$$

#### Subsystem Ingress & Egress QPS at Peak:
- **API Gateway Ingress QPS:** $1,000 \text{ QPS}$ (initial invokes) $+ 500 \text{ QPS}$ (polling/WSS sync/heartbeats) $= 1,500 \text{ QPS}$.
- **Spec Loading Router:** $1,000 \text{ QPS}$ (99% hit in Redis cache $\implies$ 10 QPS to DynamoDB).
- **LLM Gateway Dispatches:** $3,500 \text{ QPS}$ (1 LLM call per agent step).
- **Tool / MCP Execution Dispatches:** $3,500 \text{ steps} \times 1.4 \text{ avg tool calls/step} = 4,900 \text{ tool invocations/sec}$.
- **DynamoDB State Updates:** $3,500 \text{ checkpoint writes/sec} + 1,000 \text{ run status writes/sec} = 4,500 \text{ writes/sec}$.
- **OTel / Telemetry Spans:** $3,500 \text{ steps} \times 4 \text{ spans/step} = 14,000 \text{ spans/sec}$ (batched via OTel Collector).

---

## 3. Latency Budget Allocation

### 3.1 Critical Path End-to-End Latency Breakdown

For a single agent execution step (Invoke $\to$ Router $\to$ Engine $\to$ LLM $\to$ Tool $\to$ State/Telemetry $\to$ Response):

| Lifecycle Phase | Component / Operation | Dev Mode (Mock) | Prod Mode (p50) | Prod Mode (p95) | Prod Mode (p99) | SLA Budget Bound |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Ingress** | API Gateway (TLS, JWT Auth, Rate Limiter) | 1 ms | 3 ms | 8 ms | 15 ms | **< 15 ms** |
| **Routing** | Spec Cache Lookup & Prompt Template Compile | 0.5 ms | 1.5 ms | 5 ms | 12 ms | **< 15 ms** |
| **Engine Dispatch** | LangGraph Node Evaluation (In-Process) | 0.5 ms | 2 ms | 5 ms | 10 ms | **< 10 ms** |
| | *Temporal Activity Task Queue Dispatch (gRPC)* | *N/A* | *15 ms* | *35 ms* | *70 ms* | *< 80 ms* |
| **LLM Inference** | Time to First Token (TTFT) | 5 ms | 220 ms | 450 ms | 900 ms | **< 1,000 ms** |
| | Stream Generation (Tokens @ ~30 tps, ~250 tok) | 15 ms | 800 ms | 1,400 ms | 2,800 ms | **< 3,000 ms** |
| **Tool / MCP** | Local Tool Harness (Regex, Math, Sandbox) | 2 ms | 8 ms | 25 ms | 60 ms | **< 100 ms** |
| | Remote MCP Server (SSE / HTTPS / Webhook) | 5 ms | 120 ms | 320 ms | 750 ms | **< 800 ms** |
| **Persistence** | DynamoDB Step Checkpoint (State Snapshot) | 0.5 ms (SQLite) | 4 ms | 9 ms | 18 ms | **< 20 ms** |
| **Telemetry** | OTel GenAI Spans & Langfuse Traces | 0.1 ms (in-mem) | 0.8 ms | 1.5 ms | 3.0 ms | **< 5 ms (Async)** |
| **Total Step Latency** | **LangGraph Fast Turn (Local Tools)** | **~25 ms** | **~1,040 ms** | **~1,920 ms** | **~3,820 ms** | **< 4,000 ms** |
| **Total Step Latency** | **Temporal Durable Step (Remote MCP)** | **N/A** | **~1,170 ms** | **~2,250 ms** | **~4,650 ms** | **< 5,000 ms** |

```
Latency Timeline per Turn (LangGraph + Remote MCP, Prod p95 ~ 2,240 ms)
┌─────┬──────┬───────────────────────────────┬──────────────────────┬─────┬────┐
│ GW  │ Spec │ LLM TTFT + Token Generation   │ Tool / MCP Remote    │ DDB │OTel│
│ 8ms │ 5ms  │          1,850 ms             │        320 ms        │ 9ms │2ms │
└─────┴──────┴───────────────────────────────┴──────────────────────┴─────┴────┘
```

### 3.2 Streaming TTFT vs Complete Response SLA
- **User-Perceived TTFT (Streaming UI over SSE/WebSocket):**
  $$\text{TTFT}_{\text{client}} = \text{Gateway} (8\text{ms}) + \text{Spec} (5\text{ms}) + \text{Engine} (2\text{ms}) + \text{LLM TTFT} (220\text{ms}) \approx \mathbf{235 \text{ ms (p50)}} \quad (\mathbf{470 \text{ ms (p95)}})$$
- **Non-Blocking Telemetry Invariant:** Telemetry export is 100% off the critical response path via an asynchronous bounded ring-buffer flushing to an OTel Collector sidecar.

---

## 4. Storage Sizing & DynamoDB Single-Table Design

### 4.1 DynamoDB Single-Table Schema Specification

To achieve predictable single-digit millisecond latency at any throughput scale without table joins, all production runtime entities are colocated in a single DynamoDB table: `AgentPlatform_Runtime`.

#### Primary Keys & Secondary Indexes
- **Table Partition Key (`PK`):** `STRING`
- **Table Sort Key (`SK`):** `STRING`
- **GSI1:** `GSI1PK` (Partition Key), `GSI1SK` (Sort Key) — *Run / Session Timeline and Status Filter*
- **GSI2:** `GSI2PK` (Partition Key), `GSI2SK` (Sort Key) — *Tenant-level Resource Auditing & Version Lookup*

#### Entity Key Modeling Matrix

| Entity | PK Format | SK Format | GSI1PK | GSI1SK | GSI2PK | GSI2SK | Avg Size | Max Size |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **AgentSpec** | `AGENT#<AgentId>` | `VER#<VersionTag>` | `SPEC#ACTIVE` | `AGENT#<AgentId>` | `TENANT#<TenantId>` | `UPDATED#<ISO8601>` | 10 KB | 64 KB |
| **RunMetadata** | `RUN#<RunId>` | `META` | `TENANT#<TenantId>` | `STATUS#<Status>#<TS>` | `AGENT#<AgentId>` | `TS#<ISO8601>` | 2 KB | 8 KB |
| **Checkpoint** | `RUN#<RunId>` | `STEP#<StepIndex>` | `RUN#<RunId>` | `TS#<ISO8601>` | `SESSION#<SessionId>`| `STEP#<StepIndex>` | 8 KB | 48 KB |
| **TokenAuditLog**| `RUN#<RunId>` | `AUDIT#<StepIndex>`| `TENANT#<TenantId>` | `COST#<TS>` | `MODEL#<ModelName>` | `TS#<ISO8601>` | 1 KB | 4 KB |

> **Oversized State Protection:** Any state checkpoint delta or tool payload exceeding 48 KB is compressed with Zstandard (`zstd`). If the compressed payload exceeds 256 KB, it is offloaded to S3 (`s3://agent-platform-artifacts/<TenantId>/<RunId>/<StepIndex>.bin`) and replaced with an S3 URI pointer in DynamoDB.

---

### 4.2 Storage Growth & Data Volume Math

#### Assumptions (Prod Baseline Sustained):
- Sustained run volume: $200 \text{ runs/sec}$ ($17.28\text{M runs/day}$).
- Average steps per run: $3.5$ steps.
- Daily step checkpoints: $17.28\text{M} \times 3.5 = 60.48\text{M steps/day}$.
- Daily token audit records: $60.48\text{M records/day}$.

#### Daily Ingestion Breakdown

| Entity Type | Records / Day | Avg Payload Size | Daily Raw Storage (GB) | DynamoDB Attribute & Index Overhead (+15%) | Total Daily Storage (GB) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **AgentSpec** *(100 updates/day)* | 100 | 10 KB | 0.001 GB | 0.001 GB | 0.001 GB |
| **RunMetadata** | 17,280,000 | 2 KB | 34.56 GB | 5.18 GB | 39.74 GB |
| **Checkpoint (State)** | 60,480,000 | 8 KB | 483.84 GB | 72.58 GB | 556.42 GB |
| **TokenAuditLog** | 60,480,000 | 1 KB | 60.48 GB | 9.07 GB | 69.55 GB |
| **Total Daily Ingestion** | **138,240,100** | — | **578.88 GB/day** | **86.83 GB/day** | **665.71 GB/day (~0.67 TB/day)** |

---

### 4.3 Retention Capacity (30-Day vs. 90-Day)

#### 1. Unpruned Hot Storage in DynamoDB
- **30-Day DynamoDB Storage:**
  $$\text{Storage}_{30\text{d}} = 665.71 \text{ GB/day} \times 30 \text{ days} = \mathbf{19.97 \text{ TB}}$$
- **90-Day DynamoDB Storage:**
  $$\text{Storage}_{90\text{d}} = 665.71 \text{ GB/day} \times 90 \text{ days} = \mathbf{59.91 \text{ TB}}$$

#### 2. Tiered Lifecycle Architecture (TTL + S3 Data Lakehouse)
Keeping 60 TB of cold checkpoint data in DynamoDB Standard ($0.25/GB-month) would cost ~$15,000/month. We introduce a tiered lifecycle pattern:
- **DynamoDB Hot Window:** Set native DynamoDB TTL on `Checkpoint` items to **14 days** (active conversational resumption window).
- **RunMetadata & TokenAuditLog TTL:** Set to **90 days**.
- **Cold Archival Pipeline:** DynamoDB Streams $\to$ Amazon Kinesis Data Firehose $\to$ S3 Iceberg/Parquet lakehouse.
  - S3 Storage cost ($0.023/GB-month) + Parquet compression (4:1 ratio) reduces 90-day cold storage costs by **> 92%**.

```
DynamoDB (Hot 14d Checkpoints, 90d Metadata)
    │
    ▼ (DynamoDB Streams)
AWS Kinesis Firehose (Microbatching & Parquet Converter)
    │
    ▼
Amazon S3 Iceberg Lakehouse (Long-Term Token Audits & Analytics)
```

---

### 4.4 DynamoDB Capacity Unit Modeling (RCU / WCU)

#### Capacity Unit Rules:
- **1 WCU** = 1 write/sec up to 1 KB (Standard Write). For items $> 1\text{ KB}$, $\text{WCU} = \lceil \frac{\text{Size}}{1\text{ KB}} \rceil$.
- **1 RCU** = 1 strongly consistent read/sec up to 4 KB, or 2 eventually consistent reads/sec up to 4 KB.
- **GSIs:** Each write replicating to a GSI consumes WCU on the GSI equal to the item size projected.

---

#### A. Write Capacity Units (WCU) Calculation

##### Peak Write Throughput ($1,000 \text{ runs/sec}$, $3,500 \text{ steps/sec}$):

1. **RunMetadata:**
   - Size: 2 KB $\implies$ **2 base WCU**.
   - Lifecycle: 2 writes per run (Run created with `PENDING/RUNNING`, Run finalized with `COMPLETED/FAILED`).
   - Replicated to GSI1 and GSI2 $\implies$ 2 base WCU + 2 WCU (GSI1) + 2 WCU (GSI2) = **6 total WCU per write**.
   - Write rate: $1,000 \text{ runs/sec} \times 2 \text{ writes} = 2,000 \text{ writes/sec}$.
   $$\text{WCU}_{\text{RunMeta}} = 2,000 \times 6 = \mathbf{12,000 \text{ WCU}}$$

2. **Checkpoint (Step State):**
   - Size: 8 KB $\implies$ **8 base WCU**.
   - Replicated to GSI1 $\implies$ 8 base WCU + 8 WCU (GSI1) = **16 total WCU per write**.
   - Write rate: $3,500 \text{ step writes/sec}$.
   $$\text{WCU}_{\text{Checkpoint}} = 3,500 \times 16 = \mathbf{56,000 \text{ WCU}}$$

3. **TokenAuditLog:**
   - Size: 1 KB $\implies$ **1 base WCU**.
   - Replicated to GSI1 and GSI2 $\implies$ 1 + 1 + 1 = **3 total WCU per write**.
   - Write rate: $3,500 \text{ audit writes/sec}$.
   $$\text{WCU}_{\text{TokenAudit}} = 3,500 \times 3 = \mathbf{10,500 \text{ WCU}}$$

4. **Total Peak Write Capacity Required:**
   $$\text{WCU}_{\text{Peak}} = 12,000 + 56,000 + 10,500 = \mathbf{78,500 \text{ WCU}}$$

##### Sustained Write Capacity ($200 \text{ runs/sec}$, $700 \text{ steps/sec}$):
$$\text{WCU}_{\text{Sustained}} = \frac{78,500}{5} = \mathbf{15,700 \text{ WCU}}$$

---

#### B. Read Capacity Units (RCU) Calculation

Read patterns utilize **Eventually Consistent Reads** where permissible (0.5 RCU per 4 KB chunk).

##### Peak Read Throughput ($1,000 \text{ runs/sec}$):

1. **AgentSpec Fetch:**
   - Size: 10 KB $\implies \lceil 10 / 4 \rceil = 3 \text{ RCU}$ (Strongly Consistent) or **1.5 RCU** (Eventually Consistent).
   - Redis L1 cache hit rate: $99.0\%$.
   - Cache misses touching DynamoDB: $1,000 \times 0.01 = 10 \text{ req/sec}$.
   $$\text{RCU}_{\text{AgentSpec}} = 10 \times 1.5 = \mathbf{15 \text{ RCU}}$$

2. **Run Resume / State Hydration (e.g., Human-in-the-loop approval or step transition):**
   - Read latest Checkpoint (8 KB) $\implies \lceil 8 / 4 \rceil \times 0.5 = \mathbf{1.0 \text{ RCU}}$ (Eventually Consistent).
   - Frequency: ~20% of steps require remote hydration (LangGraph keeps warm memory across turns for 80%):
   - Reads: $3,500 \times 0.20 = 700 \text{ reads/sec}$.
   $$\text{RCU}_{\text{Hydration}} = 700 \times 1.0 = \mathbf{700 \text{ RCU}}$$

3. **Client Polling & Run Status Checks:**
   - Read RunMetadata (2 KB) $\implies \lceil 2 / 4 \rceil \times 0.5 = \mathbf{0.5 \text{ RCU}}$.
   - Frequency: $1,500 \text{ checks/sec}$.
   $$\text{RCU}_{\text{Status}} = 1,500 \times 0.5 = \mathbf{750 \text{ RCU}}$$

4. **Total Peak Read Capacity Required:**
   $$\text{RCU}_{\text{Peak}} = 15 + 700 + 750 = \mathbf{1,465 \text{ RCU}}$$

##### Sustained Read Capacity:
$$\text{RCU}_{\text{Sustained}} \approx \mathbf{300 \text{ RCU}}$$

---

## 5. Access Pattern & Capacity Matrix

The matrix below maps every read and write pattern across the Agent Framework & Platform lifecycle, ensuring zero table scans and bounded single-digit millisecond latency SLAs.

| Pattern ID | Access Pattern Description | Frequency / QPS (Peak) | Data Store Target | Query Operation / API Call | Partition Key (`PK`) & Sort Key (`SK`) Filter | Target Index | Latency SLA (p99) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **AP-01** | Fetch Agent Specification & Prompts by Version | 1,000 QPS (10 QPS miss) | Redis (L1) / DynamoDB (L2) | `GetItem` | `PK = AGENT#<Id>`<br>`SK = VER#<Tag>` | Base Table | < 2 ms (Redis)<br>< 8 ms (DDB) |
| **AP-02** | Initialize New Agent Run Session | 1,000 QPS | DynamoDB | `PutItem`<br>(Condition: `attribute_not_exists(PK)`) | `PK = RUN#<RunId>`<br>`SK = META` | Base Table | < 12 ms |
| **AP-03** | Persist Step Execution Checkpoint & Delta State | 3,500 QPS | DynamoDB | `PutItem` | `PK = RUN#<RunId>`<br>`SK = STEP#<Index>` | Base Table | < 15 ms |
| **AP-04** | Hydrate Latest Checkpoint for Run Resumption | 700 QPS | DynamoDB | `Query`<br>(Limit: 1, `ScanIndexForward=false`) | `PK = RUN#<RunId>`<br>`SK begins_with "STEP#"` | Base Table | < 12 ms |
| **AP-05** | Append LLM Token Consumption & Cost Audit | 3,500 QPS | DynamoDB | `PutItem` | `PK = RUN#<RunId>`<br>`SK = AUDIT#<Index>` | Base Table | < 10 ms |
| **AP-06** | Finalize Run Status & Outcome Metrics | 1,000 QPS | DynamoDB | `UpdateItem` | `PK = RUN#<RunId>`<br>`SK = META` | Base Table | < 12 ms |
| **AP-07** | List Active / In-Flight Runs by Tenant | 150 QPS | DynamoDB | `Query` | `GSI1PK = TENANT#<TenantId>`<br>`GSI1SK begins_with "STATUS#RUNNING"` | GSI1 | < 20 ms |
| **AP-08** | Query Run Execution Timeline & History | 200 QPS | DynamoDB | `Query` | `PK = RUN#<RunId>`<br>`SK between "STEP#000" AND "STEP#999"` | Base Table | < 25 ms |
| **AP-09** | Enumerate Tenant Spend & Token Consumption by Date | 20 QPS | DynamoDB / S3 Lakehouse | `Query` | `GSI1PK = TENANT#<TenantId>`<br>`GSI1SK between "COST#<Start>" AND "COST#<End>"` | GSI1 / Athena | < 35 ms (DDB)<br>< 1.5s (S3) |
| **AP-10** | Emit GenAI Spans & Execution Traces | 14,000 spans/sec | OTel Collector / Langfuse | `Export` (gRPC Batch) | In-Memory Ring Buffer $\to$ OTLP Exporter | Sidecar Buffer | < 1 ms (Critical Path) |

---

## 6. Resilience, Anti-Patterns & Bottleneck Safeguards

### 6.1 DynamoDB Partition Key Cardinality (Hot-Partition Defense)
- **Anti-Pattern:** Using low-cardinality keys such as `STATUS#RUNNING` or `DATE#2026-10-03` as the table `PK`. This concentrates 3,500+ writes/sec on a single physical partition (exceeding DynamoDB's hard limit of 1,000 WCU/partition/sec), causing HTTP 400 `ProvisionedThroughputExceededException`.
- **Enforced Solution:** 
  1. Base table partition keys ALWAYS use high-cardinality UUIDs (`RUN#<RunId>` or `AGENT#<AgentId>`).
  2. For GSI queries requiring status filtering (e.g. `TENANT#<TenantId>`), add a deterministic 4-way hash suffix (`TENANT#<TenantId>#<shard>` where `shard = hash(RunId) % 4`) whenever tenant throughput exceeds 800 WCU/sec.

### 6.2 Write Throttling & Backpressure Smoothing
- In the event of downstream LLM rate limiting or DynamoDB throttling bursts, LangGraph and Temporal worker pods maintain an in-memory token bucket rate-limiter and exponential jittered backoff (`FullJitter`, base = 50ms, cap = 2,000ms).
- Writes to `TokenAuditLog` use an internal asynchronous micro-batching buffer (`BatchWriteItem` up to 25 items or 50ms delay), reducing raw WCU consumption by bundling HTTP round-trips.

### 6.3 Temporal Task Queue Sizing
- Temporal workflow workers are separated from activity workers:
  - **Workflow Workers:** Pinned to deterministic, in-memory execution tasks (CPU-bound, thread-yielding).
  - **Activity Workers (LLM & Tool Dispatches):** Configured with asynchronous I/O thread pools and non-blocking HTTP/2 client connections to prevent pool starvation during 2–5s LLM generation phases.
