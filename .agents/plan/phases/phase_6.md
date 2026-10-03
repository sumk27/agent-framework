# Phase 6: Persistence, Telemetry & Instant API Gateway

## Goal
Implement the Single-Table DynamoDB + S3 claim-check persistence layer, OpenTelemetry GenAI spans & Prometheus metrics exporter, and the instant FastAPI server generating OpenAI-compatible endpoints, SSE streaming, and CLI management tools.

## Deliverables
1. `storage/repository.py`: Interface-driven storage contract (`AgentRepository`, `RunRepository`, `CheckpointStore`).
2. `storage/dynamo.py`: Production DynamoDB Single-Table implementation with optimistic locking and sparse GSIs.
3. `storage/claim_check.py`: Automatic S3 offloading for state snapshots and payloads > 256 KB.
4. `telemetry/otel_tracer.py`: OpenTelemetry GenAI semantic spans, token accounting, and Prometheus `/metrics`.
5. `api/server.py`: FastAPI server mounting OpenAI `/v1/chat/completions`, SSE `/stream`, `/runs`, `/export`, and `/import`.
6. `cli/main.py`: Platform CLI (`agent dev`, `agent test`, `agent deploy`, `agent rollback`).
7. `tests/test_e2e_platform.py`: Comprehensive end-to-end integration test validating the entire platform workflow.
