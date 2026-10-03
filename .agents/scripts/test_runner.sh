#!/usr/bin/env bash
set -euo pipefail

# Test runner for agent-framework (Python + pytest)
if [ -f "pyproject.toml" ] || [ -f "pytest.ini" ] || [ -f "tests" ]; then
  if command -v uv >/dev/null 2>&1; then
    uv run pytest -q
  elif command -v pytest >/dev/null 2>&1; then
    pytest -q
  else
    python3 -m unittest discover -s tests -q
  fi
elif [ -f "package.json" ]; then
  npm test -- --silent
else
  echo "No test framework configured yet. Passing initialization check."
  exit 0
fi
