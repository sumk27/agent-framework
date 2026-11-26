---
name: api-and-interface-design
description: Guides stable API and interface design, backward compatibility, and explicit contracts.
tools:
  - openapi_lint
  - schema_validator
tags:
  - api
  - architecture
  - design
version: "1.0.0"
author: "Architecture Guild"
---

# API and Interface Design Playbook

## Invariants
1. Define the contract first (OpenAPI, JSON Schema, Protobuf) before implementing business logic.
2. Respect Hyrum's Law: all observable behaviors become implicit commitments once consumers depend on them.
3. Never introduce breaking changes to existing endpoints; use expand-and-contract versioning or additive extensions.
4. Return standardized, actionable error envelopes containing structured error codes, timestamps, and request IDs.
