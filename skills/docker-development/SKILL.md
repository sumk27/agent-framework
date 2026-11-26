---
name: docker-development
description: Multi-stage Docker builds, image hardening, and container lifecycle management.
tools:
  - docker_build
  - docker_lint
tags:
  - docker
  - containers
  - devops
version: "1.0.0"
author: "Platform Engineering"
---

# Docker Development Playbook

## Invariants
1. Always use multi-stage builds (`AS build` and `FROM noble/alpine AS runtime`) to minimize production attack surface.
2. Never run container processes as root; always define and use an unprivileged system user (`appuser:appgroup`).
3. Leverage build caches effectively: copy dependency descriptors (`pom.xml`, `package.json`) before application source.
4. Pin specific base image digest or exact tags; never rely on `:latest` in production Dockerfiles.
