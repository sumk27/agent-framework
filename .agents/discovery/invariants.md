# System Invariants & Business Rules

## 1. Declarative Agent Portability Invariant
- **INV-01 (Single Source of Truth):** Every agent MUST be fully representable as a declarative manifest (`AgentSpec` in YAML/JSON). The specification is schema-validated (JSON Schema / Pydantic / Java Bean Validation).
- **INV-02 (Zero-Code Portability):** An agent exported to an `.agent.bundle` (archive containing `agent.yaml`, prompt templates, and optional local tool scripts) MUST be importable and runnable in any environment without recompiling the platform.
- **INV-03 (Instant API Generation):** Importing an `AgentSpec` into the platform MUST automatically produce:
  - An OpenAI-compatible `/v1/chat/completions` endpoint.
  - A Server-Sent Events (SSE) streaming endpoint `/v1/agents/{id}/stream`.
  - An asynchronous execution endpoint `/v1/agents/{id}/runs` with durable run tracking.
  - Interactive OpenAPI/Swagger documentation.

## 2. Pluggable Orchestration Baseline Invariant
- **INV-04 (Engine Agnostic Contract):** The platform MUST decouple the agent specification from the underlying execution runtime through an `ExecutionEngine` abstraction.
- **INV-05 (Hybrid Engine Support):**
  - **LangGraph Driver:** Lightweight, interactive graph-based execution for low-latency conversational tasks, rapid local development, and streaming.
  - **Temporal Driver:** Durable, fault-tolerant workflow execution for complex, multi-step, distributed, or long-running tasks with automatic retry and state recovery.
- **INV-06 (Engine Switching via Config):** An agent can switch between runtimes simply by updating the configuration (`runtime.engine: langgraph | temporal`) without altering prompts, tools, or API contracts.

## 3. Dev vs. Prod Environment Separation Invariant
- **INV-07 (Strict Environment Isolation):** Dev and Prod environments MUST be physically or logically isolated with separate credentials, state storage, and tool execution boundaries.
- **INV-08 (Dev Mode Capabilities):** In `dev` mode, the platform supports:
  - Hot reloading on file modification.
  - Interactive CLI REPL and debug playground.
  - Mock MCP servers and dry-run tool execution.
  - Verbose step-by-step debug tracing and inspection.
  - Local in-memory or SQLite state checkpointing.
- **INV-09 (Prod Mode Immutability):** In `prod` mode, agent versions MUST be strictly immutable (semver tagged). Once deployed, an agent version cannot be modified in-place; changes require a new version bump (`v1.0.0` -> `v1.0.1`).
- **INV-10 (Promotion Gates):** Moving an agent from Dev to Prod requires passing automated verification gates:
  - Manifest schema validation.
  - Security audit on tool execution (sandboxing validation).
  - Regression evaluation suite (eval score >= threshold).

## 4. Harness & Tool Extensibility (Local Tools + MCP)
- **INV-11 (Dual Tool Standard):** The platform tool harness MUST natively support:
  - **Local Tools:** Python callables / sandboxed scripts with strict input/output schemas.
  - **Remote Tools (MCP):** Model Context Protocol clients connecting over stdio, SSE, or HTTP transports.
- **INV-12 (Sandboxed Execution):** In production mode, local tool execution that runs arbitrary code MUST execute inside an isolated sandbox (container/subprocess limits) to prevent system compromise.

## 5. Config-Driven Telemetry & Observability
- **INV-13 (OpenTelemetry Native):** Every agent execution, workflow step, LLM interaction, and tool call MUST emit OpenTelemetry-compliant spans following GenAI semantic conventions.
- **INV-14 (Configurable Exporters):** Telemetry destination MUST be fully configurable via YAML/environment:
  - Local console / JSONL audit logger.
  - OpenTelemetry Protocol (OTLP) collectors (Datadog, Grafana Tempo, Honeycomb).
  - Dedicated LLM observability platforms (Langfuse, Arize Phoenix).
  - Prometheus metrics endpoint (`/metrics`) tracking latency percentiles (p50, p95, p99), token consumption, cost estimates, and error rates.

## 6. Interface-Driven Persistence
- **INV-15 (Repository Decoupling):** All persistence (agent specs, run states, execution logs, checkpointer) MUST be accessed through repository interfaces (`AgentRepository`, `RunRepository`, `CheckpointStore`).
- **INV-16 (Pluggable Storage):**
  - **Dev Mode / Local:** In-Memory or SQLite for zero-dependency local development.
  - **Production:** Amazon DynamoDB (Single-Table Design) with optional Redis cache for high-throughput distributed scale.
