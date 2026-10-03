# Phase 1: Core Foundation, Spec-Driven Schema & CIR Normalizer

## Goal
Implement the core declarative `AgentSpec` schema, parser, bundle manager, and the Canonical Intermediate Representation (CIR) message normalizer that standardizes conversations across LLM providers and model classes.

## Invariants & Design Rules
- All agent attributes (model classes, tools, MCPs, caching, compaction, verification tests, RBAC) must be fully declared in the Pydantic v2 schema.
- CIR normalizes all message payloads, isolating proprietary reasoning tokens (<thought>) and standardizing tool calls across providers.
- Complete import/export bundle capability (.agent.yaml, .agent.zip).

## Deliverables
1. `core/spec/models.py`: Complete `AgentSpec`, `ModelClassDef`, `ToolDef`, `MCPDef`, `CompactionConfig`, `CacheConfig`, `VerificationTest`, `RBACConfig`.
2. `core/spec/parser.py`: YAML/JSON parser with validation and semantic constraint checks.
3. `core/spec/bundle.py`: Bundle pack/unpack (.agent.zip / tarball) for zero-code portability.
4. `core/cir/message.py`: Provider-agnostic message history, token accounting, and reasoning token scrubber.
5. `tests/test_spec_schema.py`: Unit tests validating spec parsing, exports, and CIR normalization.
