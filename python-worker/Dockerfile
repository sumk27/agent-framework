FROM python:3.12-slim
WORKDIR /app

# Install uv binary
COPY --from=ghcr.io/astral-sh/uv:latest /uv /uvx /bin/

# Install system dependencies (curl for healthchecks)
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*

# Security: Non-root user
RUN groupadd -g 1001 appgroup && \
    useradd -u 1001 -g appgroup -m -s /bin/bash appuser

# Copy project configuration, docs, source code, and tests
COPY pyproject.toml README.md ./
COPY src/ ./src/
COPY tests/ ./tests/

RUN uv pip install --system -e .

RUN chown -R appuser:appgroup /app
USER appuser

ENV PORT=8000
EXPOSE 8000

HEALTHCHECK --interval=15s --timeout=5s --start-period=5s --retries=3 \
  CMD curl -f http://localhost:8000/health || exit 1

CMD ["uvicorn", "agent_worker.server:app", "--host", "0.0.0.0", "--port", "8000"]
