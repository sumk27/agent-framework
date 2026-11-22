#!/usr/bin/env bash
set -euo pipefail

# =================================================================
# Stream & SSE Pipeline Upfront Verification Runner
# Validates SSE event framing, token latency, and message bus feeds
# =================================================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/../.." && pwd)"

cd "${ROOT_DIR}"

echo "==> Running Java 25 Stream Pipeline Integration Tests..."
if [ -f "control-plane/pom.xml" ]; then
  (cd control-plane && mvn test -Dtest=StreamVerificationTest -q)
elif [ -f "pom.xml" ]; then
  mvn test -Dtest=StreamVerificationTest -q
fi

echo "==> Running Python Stream & Event Protocol Verification..."
python3 "${SCRIPT_DIR}/verify_streams.py" "$@"

echo "==> Stream & SSE Pipeline Verification complete!"
