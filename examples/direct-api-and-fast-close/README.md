# Example: Zero-LLM Direct API Calls & Dynamic Fast-Close Branching

This example demonstrates two core optimizations implemented in the Agent Platform engine:

1. **Direct Tool / API Steps (Zero-LLM Calls)**: Executing deterministic API or database lookups directly without invoking an LLM, consuming zero model tokens and incurring sub-millisecond execution latency.
2. **Dynamic Fast-Close Branching**: Inspecting structured step output and immediately terminating the workflow via `branchRoutes: { RESOLVED: END }`, preventing subsequent costly reasoning steps from executing when an issue is already resolved.

---

## Architecture Flow

```
[Trigger / Request]
        │
        ▼
┌───────────────────────────────┐
│ Step 1: fetch_order_direct    │ ◄── Zero LLM call!
│ (directTool: lookup_order)    │     Direct Python / REST / DB call
└──────────────┬────────────────┘
               │ (Order data: DELIVERED)
               ▼
┌───────────────────────────────┐
│ Step 2: evaluate_triage       │ ◄── FAST_CHEAP (gpt-4o-mini)
│ (branchRoutes evaluated)      │     Evaluates structured JSON output:
└───────┬───────────────┬───────┘     { "status": "RESOLVED" }
        │               │
  status == RESOLVED    │ status == DISPUTE
        │               │
        ▼               ▼
┌──────────────┐ ┌──────────────────────────────────────────────┐
│  [  END  ]   │ │ Step 3: dispute_resolution                   │
│ (Fast Close) │ │ (REASONING_HEAVY: claude-3-7-sonnet + tools) │
└──────────────┘ └──────────────────────┬───────────────────────┘
                                        │
                                        ▼
                                 ┌──────────────┐
                                 │  [  END  ]   │
                                 └──────────────┘
```

---

## Agent Specification Highlights

In [`agent.yaml`](./agent.yaml):

```yaml
steps:
  # STEP 1: Direct Tool/API Step (ZERO LLM CALL!)
  # Executes lookup_order directly without consuming model tokens or incurring model latency.
  - id: fetch_order_direct
    directTool: lookup_order
    next: evaluate_triage

  # STEP 2: LLM Evaluation with Fast-Close Branching
  # If the order is DELIVERED, branches immediately to END (Fast Close).
  # If the order is DISPUTED, branches to dispute_resolution.
  - id: evaluate_triage
    modelClass: FAST_CHEAP
    systemPrompt: |
      Analyze the fetched order data.
      Output valid JSON matching schema:
      - If order status is 'DELIVERED', set status to 'RESOLVED'.
      - If order status is 'LOST' or 'DAMAGED', set status to 'DISPUTE'.
    outputSchema:
      type: object
      required: [status, explanation]
      properties:
        status:
          type: string
          enum: [RESOLVED, DISPUTE]
        explanation:
          type: string
    branchRoutes:
      RESOLVED: END               # Fast Close: Terminates workflow immediately
      DISPUTE: dispute_resolution # Escalation route
    next: END

  # STEP 3: Heavy Reasoning Step (SKIPPED on Fast Close)
  - id: dispute_resolution
    modelClass: REASONING_HEAVY
    tools: [calculate_vat, process_refund]
    next: END
```

---

## Key Benefits
- **Cost Reduction**: Deterministic data extraction steps cost \$0.00 in LLM token fees.
- **Latency Optimization**: Direct step execution takes $<50$ ms instead of $2-5$ seconds of LLM inference latency.
- **Deterministic Reliability**: Eliminates hallucinations when fetching database records or invoking backend microservices.
- **Immediate Termination**: Triage tickets resolved in Step 2 stop immediately without executing unnecessary downstream agent steps.
