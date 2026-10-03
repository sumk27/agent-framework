#!/usr/bin/env bash
set -euo pipefail

CMD="${1:-help}"

case "$CMD" in
  init)
    if [ ! -d ".git" ]; then
      git init
      echo "Initialized Git repository."
    fi
    if [ ! -f ".gitignore" ]; then
      cat << 'EOF' > .gitignore
__pycache__/
*.py[cod]
*$py.class
.venv/
venv/
.env
.env.*.local
*.log
.DS_Store
.pytest_cache/
.coverage
htmlcov/
dist/
build/
*.egg-info/
EOF
    fi
    git add .
    if ! git diff --cached --quiet; then
      git commit -m "chore(checkpoint): initial project checkpoint"
    fi
    echo "Checkpoint init complete."
    ;;
  tag)
    TAG_NAME="${2:-}"
    if [ -z "$TAG_NAME" ]; then
      echo "Error: Tag name required (e.g. bash .agents/scripts/checkpoint.sh tag phase-0-complete)" >&2
      exit 1
    fi
    git add .
    if ! git diff --cached --quiet; then
      git commit -m "checkpoint: save state before tagging $TAG_NAME" || true
    fi
    git tag -f "$TAG_NAME"
    echo "Tagged checkpoint: $TAG_NAME"
    ;;
  rollback)
    TAG_NAME="${2:-}"
    if [ -z "$TAG_NAME" ]; then
      echo "Error: Tag name required to rollback (e.g. bash .agents/scripts/checkpoint.sh rollback phase-1-start)" >&2
      exit 1
    fi
    echo "Rolling back to tag: $TAG_NAME..."
    git reset --hard "$TAG_NAME"
    git clean -fd
    echo "Rolled back successfully to $TAG_NAME."
    ;;
  status)
    git status
    echo "Tags:"
    git tag -l -n1
    ;;
  *)
    echo "Usage: $0 {init|tag <tag-name>|rollback <tag-name>|status}"
    exit 1
    ;;
esac
