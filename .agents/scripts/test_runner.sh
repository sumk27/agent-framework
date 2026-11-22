#!/usr/bin/env bash
set -euo pipefail

# Dynamic polyglot test runner for agent-framework (Java 25 + Python)
PASSED=true

# 1. Run Java Control-Plane Tests (if pom.xml exists)
if [ -f "control-plane/pom.xml" ]; then
  echo "==> Running Java 25 Control-Plane Tests..."
  (cd control-plane && mvn test -q) || PASSED=false
elif [ -f "pom.xml" ]; then
  echo "==> Running Java 25 Control-Plane Tests..."
  mvn test -q || PASSED=false
fi

# 2. Run Python Worker Tests (if python-worker exists)
if [ -f "python-worker/pyproject.toml" ] || [ -f "python-worker/tests" ]; then
  echo "==> Running Python Worker Tests..."
  (cd python-worker && uv run pytest -q) || PASSED=false
fi

# 3. Run Stream & Event Pipeline Verification
echo "==> Running Stream & Event Pipeline Verification..."
python3 .agents/scripts/verify_streams.py --mode test || PASSED=false

if [ "$PASSED" = true ]; then
  echo "All tests passed successfully!"
  exit 0
else
  echo "Test failures detected!"
  exit 1
fi
