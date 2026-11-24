# 🤖 Spec-Driven Enterprise AI Agent Platform

[![Java 25 LTS](https://img.shields.io/badge/Java-25%20LTS-orange.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0.0--M1-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![Python 3.14](https://img.shields.io/badge/Python-3.14%20(uv)-blue.svg)](https://docs.astral.sh/uv/)
[![Docker Compose](https://img.shields.io/badge/Docker-Fleet%20Ready-2496ED.svg)](https://www.docker.com/)
[![Tests](https://img.shields.io/badge/Tests-249%20Passing-success.svg)](./dev.sh)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

An enterprise-grade, spec-driven platform for authoring, testing, deploying, and governing AI agents across logically isolated environments (Dev vs. Prod) within a single deployment cluster.

Featuring **Code Mode** on top of MCP, **Hybrid RAG** with document ACLs, **Ollama Local LLM** support for 100% offline private execution, and **GitOps version promotion** with optimistic concurrency locks.

---

## ⚡ Quickstart (Under 2 Minutes)

Run the interactive setup wizard to scan your environment, choose features, and launch the platform:

```bash
# 1. Clone the repository
git clone https://github.com/your-org/agent-framework.git
cd agent-framework

# 2. Run the interactive setup CLI
./dev.sh setup
```

The interactive wizard will auto-detect your local environment (including any running **Ollama** models), configure your `.env`, boot the Docker fleet, and pre-seed working sample agents.

---

## 🌐 Platform URLs & Default Credentials

Once started, the following services are live:

| Service | URL | Default Credentials | Description |
|---|---|---|---|
| **Web UI Studio** | [http://localhost:3000](http://localhost:3000) | `admin` / `admin123` | Visual Spec Studio & Testbench |
| **Control Plane API** | [http://localhost:8081](http://localhost:8081) | Basic Auth / Bearer | Spring Boot 4 REST & SSE Engine |
| **Code Mode Sandbox** | [http://localhost:8001](http://localhost:8001) | Internal | Python Worker AST Execution Fleet |
| **Interactive Swagger** | [http://localhost:8081/swagger-ui.html](http://localhost:8081/swagger-ui.html) | `admin` / `admin123` | OpenAPI 3.0 Documentation |

---

## 🌟 Core Capabilities

### ⚡ 1. Dual Execution Engines: Standard Tool Calling & Code Mode
- **Standard Tool Calling**: Turn-by-turn conversational tool execution via structured JSON function calls.
- **Code Mode on top of MCP**: Programmatic Python tool orchestration inside an AST-sandboxed runtime, cutting prompt tokens by up to **98%** with type stubs (`McpSdkGenerator`).
- **Self-Healing Runtime**: Fast AST pre-flight gate (`< 2ms`) catching syntax/security violations + crash-frame local variable feedback loops.
- **Journaled Replay**: Human-in-the-Loop (HITL) approval pause with idempotent memoized replay (zero duplicate side-effects).

### 🧠 2. Hybrid RAG (Dense Vector + BM25 Lexical)
- High-velocity document sync via `/v1/rag/sync` with semantic paragraph chunking.
- Hybrid search fusing Qdrant dense vector embeddings with BM25 lexical scores using Reciprocal Rank Fusion (RRF).
- Chunk-level Role-Based Access Control (RBAC) ensuring agents only see authorized documents.

### 🦙 3. Ollama Local LLMs (100% Free & Private)
- Seamless out-of-the-box local model support (`llama3.2`, `qwen2.5-coder`, `mistral`) via Ollama.
- Zero external cloud dependencies, zero API keys required, works completely offline.
- Drop-in OpenAI-compatible endpoints (`/v1/chat/completions`).

### 🚀 4. GitOps Single-Cluster Multi-Tenancy (Dev vs. Prod)
- Shared physical cluster logically segmented into Dev and Prod via tenant IDs and namespaces.
- **First-to-Prod Concurrency Control**: Optimistic CAS prevents branch collisions; stale dev branches are rejected with `HTTP 409 Conflict` until rebased.
- **In-Flight Session Pinning**: Active conversations stay locked to their starting version across live upgrades.

### 📊 5. Tiered Observability & Streaming
- **Minimal (Built-in)**: Zero-overhead Prometheus metrics (`/actuator/prometheus`) and health endpoints with zero extra containers.
- **Full Enterprise Analytics**: OpenTelemetry GenAI spans + Kafka execution streaming (`agent-run-results-v1`) to ClickHouse for columnar OLAP analytics.

### 🐳 6. Flexible Docker Deployment Tiers
- **Full Fleet (`./dev.sh start full`)**: All platform containers orchestrated via Docker Compose.
- **Hybrid Dev (`./dev.sh start hybrid`)**: Backing storage (Redis, DynamoDB, Qdrant) in Docker; Control Plane & Python Worker run on host for live reload and instant debugging.
- **None / Bare Metal (`./dev.sh start none`)**: 100% host execution with zero Docker containers.

---

## 🧪 Developer CLI (`./dev.sh`)

Use `./dev.sh` to manage, diagnose, and test your installation:

```bash
# Run environment diagnostics & port scanner
./dev.sh doctor

# Check live health status across all nodes
./dev.sh status

# Run all 249 automated unit, integration, and E2E tests
./dev.sh test

# Run only Python Worker tests (Sandbox, AST Gate, MCP Bridge)
./dev.sh test python

# Run only Java Control Plane unit tests
./dev.sh test java

# Run complete End-to-End test suites (Code Mode & Enterprise)
./dev.sh test e2e

# Pre-seed sample agents into the running instance
./dev.sh seed

# Tail live container fleet logs
./dev.sh logs
```

---

## 📖 Documentation Index

- 🚀 **[QUICKSTART.md](QUICKSTART.md)**: Hands-on developer guide with curl examples for Code Mode, Ollama, RAG, and Observability.
- 🏛️ **[ARCHITECTURE.md](ARCHITECTURE.md)**: Deep architectural specification, DAG workflow lifecycles, and security protocols.
- 📂 **[agents/](agents/)**: Production-ready declarative agent specifications:
  - `agents/finance-code-mode-agent.yaml` — Code Mode & HITL tool execution
  - `agents/rag-knowledge-agent.yaml` — Hybrid RAG retrieval
  - `agents/local-coder-agent.yaml` — Ollama local private coding assistant
  - `agents/devops-sre-agent.yaml` — Observability & cluster diagnostics
  - `agents/security-guard-agent.yaml` — Enterprise IAM & SAST guardrails
