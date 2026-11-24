# 🚀 Quickstart & Developer Guide

Welcome to the **Spec-Driven Enterprise AI Agent Platform**! This guide gets you up and running in under 2 minutes and walks you through testing each core capability: **Code Mode**, **Local Ollama**, **Hybrid RAG**, and **Observability**.

---

## ⚡ 1. Two-Minute Fast Track

### Step 1: Run the Interactive Setup Wizard
In the root of the repository, execute:
```bash
./dev.sh setup
```
The wizard will:
1. Run the **Environment Doctor** to scan Docker, Java, Python, and network ports.
2. Auto-detect if **Ollama** is running locally and list your installed models.
3. Ask you to select your preferred profile:
   - **`[1] Full Enterprise Stack`** *(Recommended: Code Mode + RAG + Observability)*
   - **`[2] 100% Local & Offline`** *(Ollama + Code Mode, zero cloud API keys)*
   - **`[3] Lightweight Dev`** *(Minimal RAM: Control plane & worker only)*
4. Generate a tailored `.env` file and launch the platform.

### Step 2: Open the Platform
Once started, all services are live and healthy:
- 🌐 **Web UI Frontend**: [http://localhost:3000](http://localhost:3000)
- 📡 **Control Plane API**: [http://localhost:8081](http://localhost:8081)
- ⚡ **Code Mode Worker**: [http://localhost:8001](http://localhost:8001)
- 📖 **Interactive Swagger UI**: [http://localhost:8081/swagger-ui.html](http://localhost:8081/swagger-ui.html)

**Default Credentials**:
- Administrator: `admin` / `admin123`
- Spec Author: `writer` / `write123`
- Workflow Operator: `executor` / `exec123`

---

## 🎛️ Architecture Options & Deployment Footprints

### 1. Dual Execution Engines
- **Standard Tool Calling** *(Default for conversational agents)*: The model returns structured tool call JSON turn-by-turn through conversation history.
- **Code Mode** *(Best for data transformations, math, and batch MCP tools)*: The model writes a Python script that executes inside an AST-checked sandbox, querying `mcp.<service>.<tool>()` and keeping intermediate data in local memory.

### 2. LLM Runtimes: Local vs. Cloud
- **Local Ollama (100% Private, Free, Offline)**:
  - Runs natively on your machine (`http://localhost:11434` or `host.docker.internal:11434`).
  - Zero cloud keys required; zero token/data exfiltration.
  - Tested with `llama3.2:1b`, `qwen2.5-coder`, `mistral`, and `deepseek-r1`.
  - Bound via `USE_OLLAMA=true` and [local-coder-agent.yaml](file:///Users/sumeet/workspace/agent-framework/agents/local-coder-agent.yaml).
- **Cloud Providers (Frontier Capabilities)**:
  - Frontier models from OpenAI (`gpt-4o`, `gpt-4o-mini`) and Anthropic (`claude-3-7-sonnet`).
  - Requires `OPENAI_API_KEY` or `ANTHROPIC_API_KEY`.

### 3. Feature: Hybrid RAG (Retrieval-Augmented Generation)
- **Dense Vector Search (Qdrant)** + **BM25 Lexical Keyword Matching** with Reciprocal Rank Fusion (RRF).
- **Chunk-Level RBAC Access Control**: Enforces document ACLs (`ownerGroup`, `allowedGroups`, `classification`) before chunks enter the agent's context window.
- Ingestion via `/v1/rag/sync` and query via `/v1/rag/search` or [rag-knowledge-agent.yaml](file:///Users/sumeet/workspace/agent-framework/agents/rag-knowledge-agent.yaml).

### 4. Docker Deployment Footprints: Full vs. Hybrid vs. None
- **Full Fleet (`./dev.sh start full` or `./dev.sh start`)**:
  - Entire stack containerized (Control Plane x2, Workers x2, Redis, DBs, UI).
  - Best for production simulation, CI/CD, and multi-node cluster verification.
- **Hybrid Dev (`./dev.sh start hybrid` / `./dev.sh start infra`)**:
  - Backing storage (Redis, DynamoDB, Qdrant) runs in Docker.
  - Control Plane (`mvn spring-boot:run`) and Python Worker (`uv run uvicorn`) run on your host machine for instant hot reload, breakpoint debugging, and direct Ollama connection.
- **None / Zero Docker (`./dev.sh start none`)**:
  - 100% bare metal; zero Docker containers required.

### 5. Observability Tiers
- **Minimal (Built-in)**: Exposes `/actuator/prometheus` and `/actuator/health` with structured stdout logging. **Zero extra containers and zero RAM overhead**.
- **Full Analytics**: Boots Kafka event streaming + ClickHouse columnar OLAP for high-velocity token, cost, and latency analytics.

---

| Command | Purpose |
|---|---|
| `./dev.sh doctor` | Check system dependencies, port availability, and Ollama probe |
| `./dev.sh start` | Boot up the platform Docker fleet and pre-seed sample agents |
| `./dev.sh stop` | Gracefully shut down all platform containers |
| `./dev.sh restart` | Restart control plane and worker services |
| `./dev.sh status` | Check live health endpoints across all nodes |
| `./dev.sh test` | Run all **249 automated tests** (207 Java + 42 Python) |
| `./dev.sh test e2e` | Run the complete Code Mode and Enterprise E2E test suites |
| `./dev.sh seed` | Ingest and promote all sample `agents/*.yaml` specifications |
| `./dev.sh logs` | Tail live logs from the running containers |

---

## 🧪 3. Hands-On Feature Testing Walkthroughs

Pre-seeded sample agents are automatically imported into the platform on startup:
- `finance-code-mode-agent` *(Code Mode)*
- `local-coder-agent` *(Ollama Local LLM)*
- `rag-knowledge-agent` *(Hybrid RAG)*
- `devops-sre-agent` *(Observability)*

---

### Feature A: ⚡ Code Mode Execution & Self-Healing
Code Mode allows agents to write and execute programmatic Python scripts in an AST-sandboxed sandbox, orchestrating tools via `mcp.<service>.<tool>()`.

#### 1. Run a Direct Calculation Script
```bash
curl -s -X POST http://localhost:8081/v1/agents/finance-code-mode-agent/code-mode/execute \
  -H "Content-Type: application/json" \
  -d '{
    "prompt": "Calculate VAT and order totals",
    "priorApprovedCode": "orders = [1200.0, 450.0, 99.0]\ntotal = sum(orders)\nvat = total * 0.20\nprint(f\"Gross: ${total:,.2f} | VAT: ${vat:,.2f} | Net: ${(total+vat):,.2f}\")"
  }'
```
**Expected Response**: Returns HTTP 200 with status `"COMPLETED"` and `finalOutput`: `"Gross: $1,749.00 | VAT: $349.80 | Net: $2,098.80"`.

#### 2. Human-In-The-Loop (HITL) Tool Approval Interruption
Sensitive tools (like `mcp.treasury.transfer_funds`) are marked with `requireApproval: true`:
```bash
curl -s -X POST http://localhost:8081/v1/agents/finance-code-mode-agent/code-mode/execute \
  -H "Content-Type: application/json" \
  -d '{
    "prompt": "Execute funds sweep",
    "priorApprovedCode": "mcp.treasury.transfer_funds(amount=50000, recipient=\"reserve\")\nprint(\"Done\")"
  }'
```
**Expected Response**: The platform pauses execution and returns `"status": "WAITING_APPROVAL"` with structured approval details without performing any side effect.

#### 3. Idempotent Resumption with Memoized Journal
When approved, resume with the prior execution journal. Completed tools are memoized and never re-executed:
```bash
curl -s -X POST http://localhost:8081/v1/agents/finance-code-mode-agent/code-mode/execute \
  -H "Content-Type: application/json" \
  -d '{
    "prompt": "Execute funds sweep",
    "priorApprovedCode": "mcp.treasury.transfer_funds(amount=50000, recipient=\"reserve\")\nprint(\"Done\")",
    "priorJournal": [{"service": "treasury", "tool": "transfer_funds", "output": {"status": "SETTLED"}}]
  }'
```

---

### Feature B: 🦙 100% Local Inference via Ollama (Zero Cloud Keys)
If you have [Ollama](https://ollama.ai) installed (`ollama run llama3.2:1b`), the platform can run 100% locally and privately without internet connectivity.

#### Query the Local Coder Agent via OpenAI-Compatible API:
```bash
curl -s -X POST http://localhost:8081/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{
    "model": "local-coder-agent",
    "messages": [
      {"role": "user", "content": "Write a Python one-liner to flatten a nested list of integers."}
    ]
  }'
```
The request is dynamically routed to Ollama at `http://host.docker.internal:11434/v1` and returns standard OpenAI-compatible choices.

---

### Feature C: 🧠 Hybrid RAG (Knowledge Retrieval)
Hybrid RAG fuses dense vector embeddings with BM25 lexical search and enforces document-level RBAC chunk access controls.

#### 1. Ingest Documents into Knowledge Base
```bash
curl -s -X POST http://localhost:8081/v1/rag/sync \
  -H "Content-Type: application/json" \
  -d '{
    "tenantId": "default-tenant",
    "documents": [
      {
        "documentId": "security_sop_2026.pdf",
        "title": "Corporate Security SOP",
        "text": "All employee devices must use full-disk encryption with FileVault. Production access requires FIDO2 hardware keys.",
        "version": "1.0",
        "allowedRoles": ["ROLE_EMPLOYEE"]
      }
    ]
  }'
```

#### 2. Query Knowledge Base with Hybrid Search
```bash
curl -s -X POST http://localhost:8081/v1/rag/search \
  -H "Content-Type: application/json" \
  -d '{
    "query": "What hardware is required for production access?",
    "topK": 2,
    "roles": ["ROLE_EMPLOYEE"]
  }'
```

---

### Feature D: 📊 Observability & Metrics
The platform exposes Prometheus metrics and OpenTelemetry GenAI spans out of the box:
```bash
# Check Prometheus Metrics
curl -s http://localhost:8081/actuator/prometheus | grep "jvm_memory_used_bytes"

# Check Cluster Health Status
curl -s http://localhost:8081/actuator/health
```

---

## 🧪 4. Running the Automated Test Suites

The platform includes exhaustive unit, integration, and end-to-end tests:

```bash
# Run ALL tests across Python and Java
./dev.sh test

# Run only Python Worker tests (AST Gate, Sandbox, MCP Bridge)
./dev.sh test python

# Run only Java Control Plane unit tests
./dev.sh test java

# Run complete End-to-End lifecycle suites (Code Mode + Enterprise)
./dev.sh test e2e
```

---

## ❓ 5. Troubleshooting & FAQ

#### Port collision on 8080 or 8081
Run `./dev.sh doctor` to see which process owns the port. You can change port bindings anytime in your `.env` file (e.g. `PORT=8090`).

#### Ollama connectivity inside Docker
When running the Control Plane in Docker, Ollama on your Mac/Linux host is reached via:
`OLLAMA_BASE_URL=http://host.docker.internal:11434/v1`
Make sure Ollama is running on your host machine (`ollama serve`).

#### Need a clean reset?
```bash
./dev.sh stop
docker compose down -v
./dev.sh start
```
