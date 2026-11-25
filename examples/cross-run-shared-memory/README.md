# 🧠 Cross-Run Shared & Private Memory Architecture

This example illustrates the **Enterprise Cross-Run Memory & Hard-Gate Security Architecture** in the Agent Platform.

It demonstrates how:
1. An SRE Lead agent creates and owns a team blackboard (`sre-team/infra-incidents`).
2. A Customer Support agent cross-reads the SRE incident board as a read-only guest with sensitive fields masked out.
3. Airflow-style time intervals (`context.interval.start`, `context.interval.end`) are injected automatically for periodic runs.
4. Rogue LLM actions and cross-team code modifications are strictly prevented by OS boundaries and GitHub `CODEOWNERS`.

---

## 🏛️ 1. Architecture Overview

```
                      [ SRE Department ]
                              │
                              ▼ Creates & Owns
                  sre-team/infra-incidents
                             │
            ┌────────────────┴────────────────┐
            ▼ (Full Access)                   ▼ (Read-Only + Masked)
    [ sre-incident-lead ]             [ support-triage-agent ]
     (ownerGroup: sre-team)            (ownerGroup: customer-support)
```

### Key Address Pattern: `<group>/<topic>`
- Keys use a hierarchical path: `<owner-group>/<topic>` (e.g. `sre-team/infra-incidents`).
- **Namespace Isolation**: Teams can name their boards `alerts` or `incidents` without colliding (`sre/incidents` vs `dba/incidents`).
- **Self-Documenting Ownership**: The owning department is explicit in the key name.

---

## 🔒 2. Multi-Layer Hard Gates: Why It Is 100% Secure

| Layer | Security Gate | What It Prevents |
| :--- | :--- | :--- |
| **Control Plane** | Group Whitelist Verification | An unauthorized team (e.g. `marketing`) attempting to claim `sre-team/infra-incidents` is blocked at boot with **HTTP 403 Forbidden**. |
| **Field Masking** | `publicFields` Filtering | Internal passwords, tokens, or node IPs in the incident record are stripped on the server before sending to reader agents. |
| **Worker Process** | Pre-Mounted Dicts | The Python worker has **zero database credentials and no connection to Redis**. Unclaimed keys raise instant `KeyError`. |
| **Runtime Mutation** | `ReadOnlyDict` Wrapper | If a reader agent attempts `incident["status"] = "CLOSED"`, Python raises **`PermissionError`**. |
| **Process Hygiene** | Post-Execution Cleanup | In the execution `finally:` block, `safe_globals.clear()` and `gc.collect()` run to guarantee zero memory leakage between runs. |

---

## 💻 3. Python Code Mode Usage

### SRE Lead Agent (Owner: Read & Write)
```python
# 1. Private Agent Memory (zero claims needed)
last_check = memory.private.get("last_checked_timestamp", "1970-01-01T00:00:00Z")
memory.private["last_checked_timestamp"] = context.interval.end

# 2. Airflow-Style Time Interval
print(f"Triage window: {context.interval.start} -> {context.interval.end}")

# 3. Publish to Team Blackboard (Read/Write)
memory.group["sre-team"]["infra-incidents"] = {
    "incident_id": "INC-8812",
    "status": "TRIAGING",
    "severity": "SEV-1",
    "summary": "Database connection pool exhausted in us-east-1",
    "internal_database_password": "SECRET_PASSWORD_123"  # Will be masked for readers!
}
```

### Customer Support Agent (Guest: Read-Only & Masked)
```python
# 1. Private Memory
memory.private["support_run_count"] = memory.private.get("support_run_count", 0) + 1

# 2. Cross-Read SRE Incident Board
incident = memory.group["sre-team"]["infra-incidents"]
print(f"Customer notice: Incident {incident['incident_id']} is {incident['status']}")

# --- Hard Gates in Action ---
# incident["internal_database_password"]  --> Key does not exist! Stripped by publicFields.
# incident["status"] = "RESOLVED"         --> Raises PermissionError! (READ_ONLY protection)
# memory.group["finance"]["payroll"]      --> Raises KeyError! (Unmounted group)
```

---

## 🛡️ 4. Preventing Rogue LLM Modifications & Cross-Team Code Tampering

### A. Can an LLM Become Rogue and Modify YAML Specs?
**No, by operating system and AST sandbox design:**
1. The Python worker container is completely stateless and has **no GitHub tokens or Git CLI**.
2. Pre-flight AST analysis (`code_mode_validator.py`) bans `open()`, `eval()`, `exec()`, `import os`, `import sys`, and `subprocess`.
3. Agent specs are immutable in the Control Plane at runtime.

### B. Can One Team Modify Another Team's Agent Code?
**No, by Monorepo Directory Partitioning + GitHub `.github/CODEOWNERS`:**
- Specs live in team folders:
  - `agents/sre/`
  - `agents/finance/`
  - `agents/customer-support/`
- In `.github/CODEOWNERS`:
  ```ini
  agents/sre/              @sre-team-leads @sre-core
  agents/finance/          @finance-leads @cfo-team
  agents/customer-support/ @support-leads
  ```
- With GitHub Branch Protection enabled, a PR touching `agents/sre/` **cannot be merged without approval from `@sre-team-leads`**.
