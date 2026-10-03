# Phase 3: Hybrid Orchestration Engine (LangGraph + Temporal Drivers, Cache & Compactor)

## Goal
Implement the pluggable execution engine drivers (`LangGraphDriver` and `TemporalDriver`), tiered prompt prefix cache manager, and anchor-protected context compactor.

## Deliverables
1. `engine/base.py`: Abstract `ExecutionEngine` base class defining `execute_stream()`, `execute_durable()`, `checkpoint()`, and `resume()`.
2. `engine/langgraph_driver.py`: Graph-based fast-turn execution driver with token streaming and interrupts.
3. `engine/temporal_driver.py`: Durable Temporal workflow driver with activity dispatch, retry policies, and versioned task queues.
4. `engine/prompt_cache.py`: Tiered prompt prefix cache manager (Static Invariants -> Metadata -> Ephemeral Turns).
5. `engine/compactor.py`: Rolling context compactor preserving immutable anchor system instructions.
6. `tests/test_orchestration.py`: Integration tests for both drivers, caching hits, and compaction.
