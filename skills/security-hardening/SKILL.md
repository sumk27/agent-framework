---
name: security-hardening
description: Hardens code, dependencies, and network boundaries against the OWASP Top 10 vulnerabilities.
tools:
  - sast_scanner
  - dependency_check
tags:
  - security
  - owasp
  - hardening
version: "1.0.0"
author: "SecOps"
---

# Security Hardening Playbook

## Invariants
1. Strictly validate and sanitize all external inputs at the system boundary against injection (SQLi, command injection, path traversal).
2. Never log or transmit sensitive credentials, API keys, or PII in plaintext.
3. Enforce cryptographic envelope encryption (AES-256-GCM) with KMS-managed keys for all persistent secret storage.
4. Apply the Principle of Least Privilege: all database connections, API roles, and IAM credentials must be strictly scoped.
