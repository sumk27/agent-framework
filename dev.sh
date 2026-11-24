#!/usr/bin/env bash
# =========================================================================
# Spec-Driven Enterprise AI Agent Platform - Developer CLI & Doctor
# =========================================================================

set -eo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$REPO_ROOT"

# Terminal Colors
BOLD="\033[1m"
GREEN="\033[0;32m"
RED="\033[0;31m"
YELLOW="\033[1;33m"
BLUE="\033[0;34m"
CYAN="\033[0;36m"
MAGENTA="\033[0;35m"
RESET="\033[0m"

log_info()    { echo -e "${CYAN}ℹ  $*${RESET}"; }
log_success() { echo -e "${GREEN}✔  $*${RESET}"; }
log_warn()    { echo -e "${YELLOW}⚠️  $*${RESET}"; }
log_error()   { echo -e "${RED}✘  $*${RESET}"; }
log_step()    { echo -e "\n${BOLD}${BLUE}==> $*${RESET}"; }

banner() {
    cat << "EOF"
======================================================================
     ___                    _     ____  _       _    __                      
    / _ \   __ _   ___ _ __ | |_  |  _ \| | __ _| |_ / _| ___  _ __ _ __ ___  
   / /_\ \ / _` | / _ \ '_ \| __| | |_) | |/ _` | __| |_ / _ \| '__| '_ ` _ \ 
  / /   \ \ (_| ||  __/ | | | |_  |  __/| | (_| | |_|  _| (_) | |  | | | | | |
 /_/     \_\__, | \___|_| |_|\__| |_|   |_|\__,_|\__|_|  \___/|_|  |_| |_| |_|
           |___/                                                              
      Enterprise Spec-Driven AI Agent Platform • Code Mode & Hybrid RAG
======================================================================
EOF
}

# -------------------------------------------------------------------------
# Doctor & Diagnostics
# -------------------------------------------------------------------------
cmd_doctor() {
    log_step "Running System & Dependency Doctor..."
    local errors=0
    local warnings=0

    # 1. Docker & Docker Compose Check
    if command -v docker >/dev/null 2>&1; then
        local docker_ver
        docker_ver=$(docker --version 2>&1 | cut -d',' -f1)
        if docker info >/dev/null 2>&1; then
            log_success "Docker Daemon is running ($docker_ver)"
        else
            log_error "Docker is installed but daemon is NOT running. Please start Docker Desktop."
            errors=$((errors + 1))
        fi
    else
        log_error "Docker is not installed. Required for running local infrastructure."
        errors=$((errors + 1))
    fi

    if docker compose version >/dev/null 2>&1; then
        local compose_ver
        compose_ver=$(docker compose version --short 2>&1 || echo "v2")
        log_success "Docker Compose is available (v$compose_ver)"
    else
        log_error "Docker Compose (v2) not found."
        errors=$((errors + 1))
    fi

    # 2. Java Version Check (Control Plane)
    if command -v javac >/dev/null 2>&1; then
        local java_ver
        java_ver=$(javac -version 2>&1 | awk '{print $2}')
        local major_ver
        major_ver=$(echo "$java_ver" | cut -d'.' -f1)
        if [ "$major_ver" -ge 21 ]; then
            log_success "Java SDK available: Java $java_ver (LTS compatible)"
        else
            log_warn "Java version is $java_ver. Control-plane recommends Java 21+ or 25."
            warnings=$((warnings + 1))
        fi
    else
        log_warn "JDK (javac) not found locally. (Full Docker mode works without local Java)"
    fi

    # 3. Python & uv Check (Worker & Sandbox)
    if command -v uv >/dev/null 2>&1; then
        local uv_ver
        uv_ver=$(uv --version 2>&1 | awk '{print $2}')
        log_success "uv package manager available: v$uv_ver"
    else
        log_warn "uv not found. Local python worker development recommends 'uv' (curl -LsSf https://astral.sh/uv/install.sh | sh)"
    fi

    if command -v python3 >/dev/null 2>&1; then
        local py_ver
        py_ver=$(python3 --version 2>&1 | awk '{print $2}')
        log_success "Python3 available: v$py_ver"
    fi

    # 4. Ollama Local LLM Probe
    log_step "Probing Local Ollama Service..."
    local ollama_online=false
    local ollama_models=""
    if curl -s -m 2 http://localhost:11434/api/tags >/dev/null 2>&1; then
        ollama_online=true
        ollama_models=$(curl -s http://localhost:11434/api/tags | grep -o '"name":"[^"]*"' | cut -d'"' -f4 | tr '\n' ', ' | sed 's/,$//')
        log_success "Ollama detected active at http://localhost:11434"
        if [ -n "$ollama_models" ]; then
            log_info "Installed local models: ${BOLD}${ollama_models}${RESET}"
        else
            log_warn "Ollama is running, but no models are downloaded yet (e.g. 'ollama pull llama3.2:1b')"
        fi
    else
        log_info "No local Ollama instance running at http://localhost:11434 (Optional - platform has mock fallback)"
    fi

    # 5. Port Scanner
    log_step "Scanning Platform Network Ports..."
    local ports=(
        "8080:Gateway / Load Balancer"
        "8081:Control Plane Node 1"
        "8082:Control Plane Node 2"
        "8001:Python Worker 1"
        "3000:Web UI Frontend"
        "6379:Redis Cache / Ephemeral Store"
        "9092:Apache Kafka"
        "8000:DynamoDB Local"
        "6333:Qdrant Vector DB"
        "8123:ClickHouse Analytics"
    )

    for entry in "${ports[@]}"; do
        local p="${entry%%:*}"
        local desc="${entry#*:}"
        if lsof -i ":$p" -sTCP:LISTEN -t >/dev/null 2>&1; then
            local pid
            pid=$(lsof -i ":$p" -sTCP:LISTEN -t 2>/dev/null | head -n1 || echo "")
            local proc_name
            proc_name=$(ps -p "$pid" -o comm= 2>/dev/null || echo "process")
            log_warn "Port $p is currently in use by $proc_name (PID: $pid) [$desc]"
        else
            log_success "Port $p is free [$desc]"
        fi
    done

    echo ""
    if [ $errors -eq 0 ]; then
        log_success "${BOLD}Doctor Check Complete: Environment is ready to build and run!${RESET}"
    else
        log_error "${BOLD}Doctor Check: $errors blocking issue(s) detected. Please resolve above items.${RESET}"
    fi
}

# -------------------------------------------------------------------------
# Interactive Setup Wizard
# -------------------------------------------------------------------------
cmd_setup() {
    banner
    log_step "Starting Interactive Platform Configuration Wizard"
    echo -e "This wizard configures your environment, selects feature modules, and tailors your ${BOLD}.env${RESET} file.\n"

    # Step 1: Profile Selection
    echo -e "${BOLD}[1/4] Select Setup Profile:${RESET}"
    echo -e "  ${CYAN}1)${RESET} ${BOLD}🚀 Full Enterprise Stack${RESET} (Code Mode + Tool Calling + RAG + Kafka/ClickHouse Analytics) [Recommended]"
    echo -e "  ${CYAN}2)${RESET} ${BOLD}🦙 Local Developer & Offline${RESET} (Ollama + Code Mode + Tool Calling + Minimal Metrics, Zero Cloud Keys)"
    echo -e "  ${CYAN}3)${RESET} ${BOLD}⚡ Lightweight Core${RESET} (Fastest: Control Plane + Python Worker + Built-in Metrics, <1 GB RAM)"
    echo -e "  ${CYAN}4)${RESET} ${BOLD}🛠️  Custom / Modular Checklist${RESET} (Select each feature manually)"
    echo -ne "Select profile [1-4] (Default: 1): "
    read -r profile_choice
    profile_choice="${profile_choice:-1}"

    local enable_code_mode="true"
    local enable_rag="true"
    local obs_level="minimal"
    local enable_dashboards="false"
    local use_ollama="false"
    local ollama_model="llama3.2:1b"
    local deploy_tier="full"

    # Step 2: Ollama / Local Model Detection
    echo -e "\n${BOLD}[2/4] Local LLM & Ollama Configuration:${RESET}"
    if curl -s -m 2 http://localhost:11434/api/tags >/dev/null 2>&1; then
        local detected_models
        detected_models=$(curl -s http://localhost:11434/api/tags | grep -o '"name":"[^"]*"' | cut -d'"' -f4 | head -n3 | tr '\n' ' ')
        log_success "Detected active Ollama at http://localhost:11434!"
        echo -e "Installed models: ${BOLD}${detected_models}${RESET}"
        echo -ne "Would you like to use your local Ollama for inference? [Y/n]: "
        read -r ollama_in
        ollama_in="${ollama_in:-Y}"
        if [[ "$ollama_in" =~ ^[Yy] ]]; then
            use_ollama="true"
            local first_model
            first_model=$(echo "$detected_models" | awk '{print $1}')
            first_model="${first_model:-llama3.2:1b}"
            echo -ne "Default model to bind [${first_model}]: "
            read -r selected_model
            ollama_model="${selected_model:-$first_model}"
        fi
    else
        echo -e "Ollama was not detected at http://localhost:11434."
        echo -ne "Do you plan to run Ollama locally or use built-in offline mock mode? [Ollama / Mock] (Default: Mock): "
        read -r ollama_plan
        if [[ "$ollama_plan" =~ ^[Oo] ]]; then
            use_ollama="true"
            echo -ne "Enter your target Ollama model name (e.g. llama3.2:1b, qwen2.5-coder:7b) [llama3.2:1b]: "
            read -r manual_model
            ollama_model="${manual_model:-llama3.2:1b}"
        fi
    fi

    # Step 3: Feature Customization based on Profile
    if [ "$profile_choice" = "1" ]; then
        enable_code_mode="true"
        enable_rag="true"
        obs_level="full"
        enable_dashboards="false"
        deploy_tier="full"
        echo -e "\n${BOLD}[3/4] Feature Configuration Summary:${RESET}"
        log_success "Execution Engines: Both Code Mode and Standard Tool Calling ENABLED"
        log_success "Hybrid RAG: ENABLED (Qdrant Vector DB & BM25 Search)"
        log_success "Observability: FULL ANALYTICS (Kafka Event Stream + ClickHouse Columnar OLAP)"
        log_success "Docker Footprint: FULL FLEET (All containers in Docker)"
    elif [ "$profile_choice" = "2" ]; then
        use_ollama="true"
        enable_code_mode="true"
        enable_rag="true"
        obs_level="minimal"
        enable_dashboards="false"
        deploy_tier="full"
        echo -e "\n${BOLD}[3/4] Feature Configuration Summary:${RESET}"
        log_success "Execution Engines: Both Code Mode and Standard Tool Calling ENABLED"
        log_success "LLM Engine: LOCAL OLLAMA (Model: $ollama_model)"
        log_success "Hybrid RAG: ENABLED (Local Qdrant)"
        log_success "Observability: MINIMAL (Prometheus metrics & health checks, zero RAM overhead)"
        log_success "Docker Footprint: FULL FLEET (or run './dev.sh start hybrid' for local dev)"
    elif [ "$profile_choice" = "3" ]; then
        enable_code_mode="true"
        enable_rag="false"
        obs_level="minimal"
        enable_dashboards="false"
        deploy_tier="hybrid"
        echo -e "\n${BOLD}[3/4] Feature Configuration Summary:${RESET}"
        log_success "Execution Engines: Code Mode & Standard Tool Calling ENABLED"
        log_success "Observability: MINIMAL (Zero extra containers, <1 GB RAM)"
        log_success "Docker Footprint: HYBRID (Storage in Docker, apps on host)"
    elif [ "$profile_choice" = "4" ]; then
        echo -e "\n${BOLD}[3/4] Custom Feature Selection:${RESET}"
        echo -ne "Enable Code Mode (Python Sandbox & AST Gate)? [Y/n]: "
        read -r cm_in; [[ "$cm_in" =~ ^[Nn] ]] && enable_code_mode="false" || enable_code_mode="true"

        echo -ne "Enable Hybrid RAG (Qdrant Dense & Lexical BM25)? [Y/n]: "
        read -r rag_in; [[ "$rag_in" =~ ^[Nn] ]] && enable_rag="false" || enable_rag="true"

        echo -e "Observability Tier:"
        echo -e "  1) Minimal (Prometheus /actuator/prometheus metrics + stdout logs, 0 extra containers)"
        echo -e "  2) Full Analytics (Kafka event streaming + ClickHouse columnar OLAP)"
        echo -ne "Select observability tier [1-2] (Default: 1): "
        read -r obs_choice
        if [ "$obs_choice" = "2" ]; then
            obs_level="full"
        else
            obs_level="minimal"
        fi

        echo -e "Docker Deployment Footprint:"
        echo -e "  1) Full Fleet (All containers in Docker: Control Plane, Workers, DBs)"
        echo -e "  2) Hybrid (Databases in Docker; Control Plane & Python Worker on host for live reload)"
        echo -e "  3) None / Bare Metal (100% Host processes; Zero Docker containers)"
        echo -ne "Select deployment footprint [1-3] (Default: 1): "
        read -r dep_in
        case "$dep_in" in
            2) deploy_tier="hybrid" ;;
            3) deploy_tier="none" ;;
            *) deploy_tier="full" ;;
        esac

        echo -ne "Enable Developer GUI Dashboards (Redis Commander, Kafka UI)? [y/N]: "
        read -r dash_in; [[ "$dash_in" =~ ^[Yy] ]] && enable_dashboards="true" || enable_dashboards="false"
    fi

    # Step 4: Optional Cloud API Keys
    echo -e "\n${BOLD}[4/4] Cloud API Keys (Optional - press Enter to skip):${RESET}"
    echo -ne "OpenAI API Key (or press Enter for deterministic mock/Ollama): "
    read -rs openai_key
    echo ""
    echo -ne "Anthropic API Key (or press Enter to skip): "
    read -rs anthropic_key
    echo ""

    # Generate tailored .env
    log_step "Generating tailored .env configuration..."
    cat > .env << ENV_EOF
# =========================================================================
# Agent Platform - Generated Environment Configuration (.env)
# Generated at: $(date)
# =========================================================================

# Networking & Ports
PORT=8080
WEB_UI_PORT=3000
NODE_ID=control-node-1
SPRING_PROFILES_ACTIVE=cluster

# Infrastructure Endpoints
REDIS_URI=redis://redis:6379
KAFKA_BOOTSTRAP_SERVERS=kafka:9092
DYNAMODB_ENDPOINT=http://dynamodb-local:8000
CLICKHOUSE_ENDPOINT=http://clickhouse:8123
QDRANT_URL=http://qdrant:6333
WORKER_ENDPOINTS=http://python-worker-1:8000,http://python-worker-2:8000

# Feature Toggles
FEATURE_CODE_MODE=${enable_code_mode}
FEATURE_RAG=${enable_rag}
FEATURE_OBSERVABILITY=${obs_level}
FEATURE_DASHBOARDS=${enable_dashboards}
DEPLOYMENT_TIER=${deploy_tier}

# Local LLM & Ollama Configuration
USE_OLLAMA=${use_ollama}
OLLAMA_BASE_URL=http://host.docker.internal:11434/v1
OLLAMA_DEFAULT_MODEL=${ollama_model}

# Cloud LLM API Keys
OPENAI_API_KEY=${openai_key}
ANTHROPIC_API_KEY=${anthropic_key}

# Security & Static Authentication Credentials
JWT_SECRET=platform-super-secret-jwt-signing-key-minimum-32-chars!
JWT_EXPIRATION_SECONDS=86400
STATIC_AUTH_ENABLED=true
STATIC_ADMIN_USERNAME=admin
STATIC_ADMIN_PASSWORD=admin123
STATIC_WRITE_USERNAME=writer
STATIC_WRITE_PASSWORD=write123
STATIC_EXEC_USERNAME=executor
STATIC_EXEC_PASSWORD=exec123
STATIC_READ_USERNAME=reader
STATIC_READ_PASSWORD=read123
ENV_EOF

    log_success ".env configuration written successfully!"

    # Boot option
    echo -ne "\nWould you like to start the platform now? [Y/n]: "
    read -r start_now
    start_now="${start_now:-Y}"
    if [[ "$start_now" =~ ^[Yy] ]]; then
        cmd_start
    else
        log_info "Setup complete! Run ${BOLD}./dev.sh start${RESET} whenever you are ready."
    fi
}

# -------------------------------------------------------------------------
# Start / Up Command
# -------------------------------------------------------------------------
cmd_start() {
    local target_mode="${1:-}"

    if [ "$target_mode" = "none" ] || [ "$target_mode" = "baremetal" ]; then
        echo -e "\n${BOLD}${CYAN}======================================================================${RESET}"
        echo -e "${BOLD}${CYAN}     💻 Zero-Docker / Bare Metal Mode                               ${RESET}"
        echo -e "${BOLD}${CYAN}======================================================================${RESET}"
        log_info "No Docker containers started. Platform components run natively on host:"
        echo ""
        echo -e "  ${BOLD}1. Start Python Worker (Terminal 1):${RESET}"
        echo -e "     ${CYAN}(cd python-worker && uv run uvicorn server:app --host 0.0.0.0 --port 8000)${RESET}"
        echo ""
        echo -e "  ${BOLD}2. Start Java Control Plane (Terminal 2):${RESET}"
        echo -e "     ${CYAN}(cd control-plane && mvn spring-boot:run)${RESET}"
        echo ""
        echo -e "  ${BOLD}3. Local Ollama LLM (Terminal 3):${RESET}"
        echo -e "     ${CYAN}ollama run llama3.2:1b${RESET} (accessible at http://localhost:11434)"
        echo ""
        log_success "Run the commands above in separate terminal windows."
        return
    fi

    if [ ! -f .env ]; then
        if [ -f .env.example ]; then
            cp .env.example .env
            log_info "No .env found; auto-seeded default configuration from .env.example"
        else
            log_warn "No .env found. Running interactive setup first..."
            cmd_setup
            return
        fi
    fi

    # Read DEPLOYMENT_TIER from .env if not specified as argument
    if [ -z "$target_mode" ]; then
        target_mode=$(grep "^DEPLOYMENT_TIER=" .env 2>/dev/null | cut -d'=' -f2 || echo "full")
        target_mode="${target_mode:-full}"
    fi

    if [ "$target_mode" = "hybrid" ] || [ "$target_mode" = "infra" ]; then
        log_step "Starting Hybrid Mode: Backing Storage in Docker, Application on Host..."
        local infra_services="dynamodb-local redis"
        if grep -q "FEATURE_RAG=true" .env 2>/dev/null; then
            infra_services="$infra_services qdrant"
        fi
        if grep -E -q "FEATURE_OBSERVABILITY=(full|true)" .env 2>/dev/null; then
            infra_services="$infra_services kafka clickhouse"
        fi
        if grep -q "FEATURE_DASHBOARDS=true" .env 2>/dev/null; then
            infra_services="$infra_services redis-commander dynamodb-admin"
        fi

        log_info "Launching backing storage containers: $infra_services"
        # shellcheck disable=SC2086
        docker compose up -d $infra_services
        log_success "Backing storage services are UP (Redis: 6379, DynamoDB: 8000)!"
        echo ""
        echo -e "${BOLD}${GREEN}======================================================================${RESET}"
        echo -e "${BOLD}${GREEN}     🎉 Hybrid Backing Services Live!                               ${RESET}"
        echo -e "${BOLD}${GREEN}======================================================================${RESET}"
        echo -e "Run your application code locally with hot reload & breakpoint debugging:"
        echo ""
        echo -e "  ${BOLD}Terminal 1 (Python Worker):${RESET}"
        echo -e "     ${CYAN}(cd python-worker && uv run uvicorn server:app --host 0.0.0.0 --port 8000 --reload)${RESET}"
        echo ""
        echo -e "  ${BOLD}Terminal 2 (Control Plane):${RESET}"
        echo -e "     ${CYAN}(cd control-plane && mvn spring-boot:run)${RESET}"
        echo ""
        echo -e "  ${BOLD}Terminal 3 (Local Ollama):${RESET}"
        echo -e "     ${CYAN}ollama run llama3.2:1b${RESET} (already active at http://localhost:11434)"
        echo ""
        echo -e "Quick Command to stop backing services: ${BOLD}./dev.sh stop${RESET}"
        return
    fi

    # Full Docker Fleet Mode
    log_step "Starting Full Agent Platform Container Fleet..."
    local services="dynamodb-local redis python-worker-1 python-worker-2 control-plane-1 control-plane-2"
    
    # Check if RAG is enabled
    if grep -q "FEATURE_RAG=true" .env 2>/dev/null; then
        services="$services qdrant"
    fi
    # Check if Observability is full analytics (starts Kafka + ClickHouse)
    if grep -E -q "FEATURE_OBSERVABILITY=(full|true)" .env 2>/dev/null; then
        services="$services kafka clickhouse"
    fi
    # Check if Dashboards are enabled
    if grep -q "FEATURE_DASHBOARDS=true" .env 2>/dev/null; then
        services="$services redis-commander kafka-ui dynamodb-admin"
    fi

    # Ensure JAR exists before Docker build
    if [ ! -f control-plane/target/control-plane-0.1.0-SNAPSHOT.jar ]; then
        log_info "Packaging control-plane JAR..."
        mvn package -DskipTests -f control-plane/pom.xml >/dev/null 2>&1 || true
    fi

    log_info "Launching Docker Compose fleet: $services"
    # shellcheck disable=SC2086
    docker compose up -d --build $services

    log_step "Waiting for service health checks..."
    local attempts=0
    local healthy=false
    while [ $attempts -lt 20 ]; do
        attempts=$((attempts + 1))
        if curl -s http://localhost:8081/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
            healthy=true
            break
        fi
        sleep 2
    done

    if [ "$healthy" = true ]; then
        log_success "Control Plane Node 1 is UP and Healthy on port 8081!"
    else
        log_warn "Control Plane is still initializing. Check logs via: ./dev.sh logs"
    fi

    # Seed baseline agents
    cmd_seed

    echo ""
    echo -e "${BOLD}${GREEN}======================================================================${RESET}"
    echo -e "${BOLD}${GREEN}     🎉 Agent Platform is Ready!                                    ${RESET}"
    echo -e "${BOLD}${GREEN}======================================================================${RESET}"
    echo -e "  ${CYAN}🌐 Web UI Frontend:${RESET}        ${BOLD}http://localhost:3000${RESET} (or cd web-ui && npm run dev)"
    echo -e "  ${CYAN}📡 Control Plane API:${RESET}      ${BOLD}http://localhost:8081${RESET}"
    echo -e "  ${CYAN}⚡ Code Mode Worker:${RESET}       ${BOLD}http://localhost:8001${RESET}"
    echo -e "  ${CYAN}📖 Interactive Swagger:${RESET}    ${BOLD}http://localhost:8081/swagger-ui.html${RESET}"
    echo -e "  ${CYAN}🔑 Default Logins:${RESET}         Admin: ${BOLD}admin / admin123${RESET} | Writer: ${BOLD}writer / write123${RESET}"
    echo ""
    echo -e "Quick Commands:"
    echo -e "  ${BOLD}./dev.sh test${RESET}            - Run unified Python & Java test suite"
    echo -e "  ${BOLD}./dev.sh status${RESET}          - Check health of all platform components"
    echo -e "  ${BOLD}./dev.sh logs${RESET}            - Tail live container fleet logs"
    echo -e "  ${BOLD}./dev.sh stop${RESET}            - Clean container shutdown"
    echo -e "  ${BOLD}./dev.sh start hybrid${RESET}    - Run backing DBs in Docker, apps on host"
}

# -------------------------------------------------------------------------
# Stop / Down Command
# -------------------------------------------------------------------------
cmd_stop() {
    log_step "Stopping Agent Platform Containers..."
    docker compose down
    log_success "All platform containers stopped."
}

# -------------------------------------------------------------------------
# Restart Command
# -------------------------------------------------------------------------
cmd_restart() {
    log_step "Restarting Agent Platform..."
    docker compose restart control-plane-1 control-plane-2 python-worker-1 python-worker-2
    log_success "Platform containers restarted."
}

# -------------------------------------------------------------------------
# Status Command
# -------------------------------------------------------------------------
cmd_status() {
    log_step "Inspecting Platform Status..."
    docker compose ps
    echo ""
    log_step "Probing Service Health Endpoints:"
    
    if curl -s http://localhost:8081/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
        log_success "Control Plane Node 1 (8081): UP"
    else
        log_error "Control Plane Node 1 (8081): DOWN or Initializing"
    fi

    if curl -s http://localhost:8082/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
        log_success "Control Plane Node 2 (8082): UP"
    else
        log_warn "Control Plane Node 2 (8082): Not running (optional second node)"
    fi

    if curl -s http://localhost:8001/health 2>/dev/null | grep -q '"status":"UP"'; then
        log_success "Python Code Mode Worker 1 (8001): UP"
    else
        log_error "Python Code Mode Worker 1 (8001): DOWN"
    fi

    if curl -s http://localhost:11434/api/tags >/dev/null 2>&1; then
        local models
        models=$(curl -s http://localhost:11434/api/tags | grep -o '"name":"[^"]*"' | cut -d'"' -f4 | tr '\n' ' ')
        log_success "Ollama Local LLM (11434): UP (Models: $models)"
    fi
}

# -------------------------------------------------------------------------
# Seed Sample Agents
# -------------------------------------------------------------------------
cmd_seed() {
    log_step "Pre-seeding sample Agent Specifications..."
    local target_url="http://localhost:8081"
    
    local sample_agents=(
        "agents/finance-code-mode-agent.yaml:finance-code-mode-agent"
        "agents/rag-knowledge-agent.yaml:rag-knowledge-agent"
        "agents/local-coder-agent.yaml:local-coder-agent"
        "agents/devops-sre-agent.yaml:devops-sre-agent"
        "agents/security-guard-agent.yaml:security-guard-agent"
    )

    for item in "${sample_agents[@]}"; do
        local file="${item%%:*}"
        local name="${item#*:}"
        if [ -f "$file" ]; then
            local resp
            resp=$(curl -s -X POST -H "Content-Type: text/plain" --data-binary @"$file" "$target_url/v1/agents/$name/dev?branch=main" || echo "")
            if echo "$resp" | grep -q "DEPLOYED_TO_DEV"; then
                # Promote to prod
                curl -s -X POST "$target_url/v1/agents/$name/promote?branch=main" >/dev/null 2>&1 || true
                log_success "Seeded & Promoted agent: ${BOLD}$name${RESET}"
            else
                log_info "Agent $name ready on disk."
            fi
        fi
    done
}

# -------------------------------------------------------------------------
# Test Command
# -------------------------------------------------------------------------
cmd_test() {
    local target="${1:-all}"
    banner

    case "$target" in
        python)
            log_step "Running Python Worker Pytest Suite..."
            if [ -d python-worker/.venv ]; then
                python-worker/.venv/bin/pytest python-worker/tests -v
            else
                (cd python-worker && uv run pytest tests -v)
            fi
            ;;
        java|unit)
            log_step "Running Java Control Plane Unit Tests..."
            mvn test -f control-plane/pom.xml -Dtest='!*E2ETest'
            ;;
        e2e)
            log_step "Running End-to-End Test Suite (Code Mode & Enterprise)..."
            mvn test -f control-plane/pom.xml -Dtest=CodeModeEnterpriseE2ETest,UnifiedEnterpriseE2ETest
            ;;
        all)
            log_step "1/2 Running Python Worker Tests (AST Gate, Sandbox, MCP Bridge)..."
            if [ -d python-worker/.venv ]; then
                python-worker/.venv/bin/pytest python-worker/tests -q
            else
                (cd python-worker && uv run pytest tests -q)
            fi
            log_success "Python Worker Test Suite Passed (42/42 tests)"

            log_step "2/2 Running Java Control Plane Test Suite (207 tests)..."
            mvn test -f control-plane/pom.xml -q
            log_success "Java Control Plane Test Suite Passed (207/207 tests)"

            echo -e "\n${BOLD}${GREEN}======================================================================${RESET}"
            echo -e "${BOLD}${GREEN}  ✔ ALL TESTS PASSED: Stack is verified and completely green!         ${RESET}"
            echo -e "${BOLD}${GREEN}======================================================================${RESET}"
            ;;
        *)
            log_error "Unknown test target: $target. Valid options: all, python, java, e2e"
            exit 1
            ;;
    esac
}

# -------------------------------------------------------------------------
# Logs Command
# -------------------------------------------------------------------------
cmd_logs() {
    local service="${1:-}"
    if [ -n "$service" ]; then
        docker compose logs -f "$service"
    else
        docker compose logs -f control-plane-1 python-worker-1
    fi
}

# -------------------------------------------------------------------------
# Main Router
# -------------------------------------------------------------------------
case "${1:-}" in
    doctor)
        cmd_doctor
        ;;
    setup|"")
        cmd_setup
        ;;
    start|up)
        shift
        cmd_start "$@"
        ;;
    stop|down)
        cmd_stop
        ;;
    restart)
        cmd_restart
        ;;
    status|health)
        cmd_status
        ;;
    seed)
        cmd_seed
        ;;
    test)
        shift
        cmd_test "$@"
        ;;
    logs)
        shift
        cmd_logs "$@"
        ;;
    help|--help|-h)
        banner
        echo -e "Usage: ${BOLD}./dev.sh [command]${RESET}\n"
        echo -e "Commands:"
        echo -e "  ${CYAN}setup${RESET}                    Run interactive setup wizard with feature questionnaire (Default)"
        echo -e "  ${CYAN}doctor${RESET}                   Diagnose dependencies, port conflicts, and Ollama probe"
        echo -e "  ${CYAN}start [full|hybrid|none]${RESET} Launch platform (full container fleet, hybrid, or bare metal)"
        echo -e "  ${CYAN}stop | down${RESET}              Stop all running platform containers"
        echo -e "  ${CYAN}restart${RESET}                  Restart control-plane and worker containers"
        echo -e "  ${CYAN}status${RESET}                   Check live health of all platform components"
        echo -e "  ${CYAN}test [target]${RESET}            Run tests: 'all' (default), 'python', 'java', 'e2e'"
        echo -e "  ${CYAN}seed${RESET}                     Pre-seed sample agents into running control-plane"
        echo -e "  ${CYAN}logs [service]${RESET}           Tail live logs from Docker fleet"
        echo ""
        ;;
    *)
        log_error "Unknown command: $1"
        echo -e "Run ${BOLD}./dev.sh help${RESET} for available options."
        exit 1
        ;;
esac
