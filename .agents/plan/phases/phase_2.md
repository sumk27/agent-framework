# Phase 2: Security: AgentSAST Analyzer & Singleflight Token Broker

## Goal
Implement the static security vulnerability analyzer (`AgentSAST`) and the centralized `TokenBroker` to prevent secret leaks, SSRF, injection risks, and RFC 6819 OAuth2 token family revoking during parallel tool fan-out.

## Deliverables
1. `security/sast/analyzer.py`: AST scanner and YAML inspector.
2. `security/sast/rules.py`: Secret detection (regex/entropy), dangerous functions (`exec`, `eval`, `shell=True`), SSRF address checkers, prompt injection delimiter checks.
3. `security/token_broker/broker.py`: Centralized token broker with singleflight mutex, pre-emptive token refresh, and per-user delegated credential resolution.
4. `tests/test_sast.py`: Unit tests for detecting known vulnerabilities and passing safe specs.
5. `tests/test_token_broker.py`: Concurrency test proving parallel tool calls don't invalidate refresh tokens.
