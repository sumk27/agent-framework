import {
  MCPDefinition,
  PythonWorkerToolDef,
  ModelProviderConfig,
  AgentModelClassConfig,
} from './types';

export interface AgentDefinition {
  id: string;
  name: string;
  version: string;
  environment: 'dev' | 'prod';
  description: string;
  instructions?: string;
  inputSchema?: Record<string, unknown>;
  ownerGroup: string;
  allowedGroups: string[];
  allowedUsers: string[];
  requireApprovalToDeploy: boolean;
  tags: string[];
  modelClasses: {
    fastCheap: string;
    reasoningHeavy: string;
  };
  modelConfigs: {
    FAST_CHEAP: AgentModelClassConfig;
    REASONING_HEAVY: AgentModelClassConfig;
    [key: string]: AgentModelClassConfig;
  };
  tools: string[];
  mcpServers: MCPDefinition[];
  customTools: PythonWorkerToolDef[];
  steps: Array<{
    id: string;
    modelClass: string;
    tools: string[];
    systemPrompt?: string;
    outputSchema?: Record<string, unknown>;
    next?: string;
    timeoutSeconds?: number;
  }>;
  yamlContent: string;
  gitCommitSha?: string;
  gitBranch?: string;
  deployedAt?: string;
}

export interface UserProfile {
  userId: string;
  name: string;
  email: string;
  groups: string[];
  isSystemAdmin: boolean;
  avatarUrl?: string | null;
  provider?: string;
  status?: 'ACTIVE' | 'SUSPENDED';
  tenantId?: string;
  createdAt?: string;
  lastLoginAt?: string;
}

export const USER_PROFILES: UserProfile[] = [
  {
    userId: 'admin',
    name: 'System Administrator',
    email: 'admin@company.com',
    groups: ['platform-admin', 'admins'],
    isSystemAdmin: true,
    provider: 'static',
  },
  {
    userId: 'writer',
    name: 'Spec Writer',
    email: 'writer@company.com',
    groups: ['engineering', 'spec-writer'],
    isSystemAdmin: false,
    provider: 'static',
  },
  {
    userId: 'executor',
    name: 'Workflow Operator',
    email: 'executor@company.com',
    groups: ['operator', 'executor'],
    isSystemAdmin: false,
    provider: 'static',
  },
  {
    userId: 'reader',
    name: 'Platform Viewer',
    email: 'reader@company.com',
    groups: ['viewer', 'reader'],
    isSystemAdmin: false,
    provider: 'static',
  },
];

// =========================================================================
// Global Model Providers Registry
// =========================================================================

export const GLOBAL_MODEL_PROVIDERS: ModelProviderConfig[] = [
  {
    id: 'openai',
    name: 'OpenAI',
    description: 'Industry-standard frontier models including GPT-4o and o-series reasoning models.',
    apiKey: 'sk-proj-••••••••••••••••••••••••',
    organizationId: 'org-enterprise-core',
    isConfigured: true,
    status: 'online',
    latencyMs: 145,
    models: [
      { id: 'gpt-4o', name: 'GPT-4o (Omni)', contextWindow: 128000, pricing: '$2.50 / $10.00 MTok', category: 'flagship' },
      { id: 'gpt-4o-mini', name: 'GPT-4o Mini', contextWindow: 128000, pricing: '$0.15 / $0.60 MTok', category: 'fast' },
      { id: 'o1', name: 'o1 (Deep Reasoning)', contextWindow: 200000, pricing: '$15.00 / $60.00 MTok', category: 'reasoning' },
      { id: 'o3-mini', name: 'o3-mini (High Speed Reasoning)', contextWindow: 200000, pricing: '$1.10 / $4.40 MTok', category: 'reasoning' },
      { id: 'gpt-4-turbo', name: 'GPT-4 Turbo', contextWindow: 128000, pricing: '$10.00 / $30.00 MTok', category: 'flagship' },
    ],
  },
  {
    id: 'anthropic',
    name: 'Anthropic Claude',
    description: 'Constitutional AI models with superior code synthesis, tool reasoning, and thinking budgets.',
    apiKey: 'sk-ant-••••••••••••••••••••••••',
    isConfigured: true,
    status: 'online',
    latencyMs: 162,
    models: [
      { id: 'claude-3-7-sonnet', name: 'Claude 3.7 Sonnet (Hybrid Reasoning)', contextWindow: 200000, pricing: '$3.00 / $15.00 MTok', category: 'reasoning' },
      { id: 'claude-3-5-sonnet', name: 'Claude 3.5 Sonnet', contextWindow: 200000, pricing: '$3.00 / $15.00 MTok', category: 'flagship' },
      { id: 'claude-3-5-haiku', name: 'Claude 3.5 Haiku', contextWindow: 200000, pricing: '$0.80 / $4.00 MTok', category: 'fast' },
      { id: 'claude-3-opus', name: 'Claude 3 Opus', contextWindow: 200000, pricing: '$15.00 / $75.00 MTok', category: 'flagship' },
    ],
  },
  {
    id: 'google',
    name: 'Google Gemini',
    description: 'Long-context multimodal architecture with native 2-million token working memory.',
    apiKey: 'AIzaSy••••••••••••••••••••••••',
    isConfigured: true,
    status: 'online',
    latencyMs: 118,
    models: [
      { id: 'gemini-2.5-pro', name: 'Gemini 2.5 Pro (Thinking & Multimodal)', contextWindow: 2000000, pricing: '$1.25 / $5.00 MTok', category: 'reasoning' },
      { id: 'gemini-2.5-flash', name: 'Gemini 2.5 Flash', contextWindow: 1000000, pricing: '$0.075 / $0.30 MTok', category: 'fast' },
      { id: 'gemini-2.0-flash', name: 'Gemini 2.0 Flash', contextWindow: 1000000, pricing: '$0.10 / $0.40 MTok', category: 'fast' },
      { id: 'gemini-1.5-pro', name: 'Gemini 1.5 Pro', contextWindow: 2000000, pricing: '$3.50 / $10.50 MTok', category: 'flagship' },
    ],
  },
  {
    id: 'ollama',
    name: 'Ollama & Local LLMs',
    description: 'Self-hosted inference running local weights such as DeepSeek-R1 and Llama 3.3.',
    baseUrl: 'http://localhost:11434',
    isConfigured: true,
    status: 'online',
    latencyMs: 38,
    models: [
      { id: 'deepseek-r1:70b', name: 'DeepSeek-R1 70B (Local Reasoning)', contextWindow: 128000, pricing: 'Free (Local GPU)', category: 'reasoning' },
      { id: 'llama-3.3-70b', name: 'Llama 3.3 70B Instruct', contextWindow: 128000, pricing: 'Free (Local GPU)', category: 'flagship' },
      { id: 'qwen-2.5-coder:32b', name: 'Qwen 2.5 Coder 32B', contextWindow: 64000, pricing: 'Free (Local GPU)', category: 'fast' },
      { id: 'mistral-nemo:12b', name: 'Mistral Nemo 12B', contextWindow: 128000, pricing: 'Free (Local GPU)', category: 'fast' },
    ],
  },
  {
    id: 'bedrock',
    name: 'AWS Bedrock',
    description: 'Enterprise VPC-contained foundational models with AWS IAM role delegation.',
    region: 'us-east-1',
    isConfigured: true,
    status: 'online',
    latencyMs: 180,
    models: [
      { id: 'anthropic.claude-3-5-sonnet-v2', name: 'Bedrock Claude 3.5 Sonnet', contextWindow: 200000, pricing: 'AWS Metered', category: 'flagship' },
      { id: 'amazon.nova-pro-v1', name: 'Amazon Nova Pro', contextWindow: 300000, pricing: 'AWS Metered', category: 'flagship' },
      { id: 'meta.llama3-70b-instruct-v1', name: 'Meta Llama 3 70B', contextWindow: 128000, pricing: 'AWS Metered', category: 'fast' },
    ],
  },
  {
    id: 'azure',
    name: 'Azure OpenAI',
    description: 'Private Microsoft Azure tenant-isolated deployments with SOC2 and FedRAMP compliance.',
    baseUrl: 'https://eastus.api.cognitive.microsoft.com',
    isConfigured: false,
    status: 'unconfigured',
    models: [
      { id: 'azure-gpt-4o', name: 'Azure GPT-4o Deployment', contextWindow: 128000, pricing: 'Azure Enterprise', category: 'flagship' },
      { id: 'azure-o1', name: 'Azure o1 Deployment', contextWindow: 200000, pricing: 'Azure Enterprise', category: 'reasoning' },
    ],
  },
];

// =========================================================================
// Global MCP Servers Catalog
// =========================================================================

export const GLOBAL_MCP_SERVERS: MCPDefinition[] = [
  {
    name: 'zendesk-mcp',
    displayName: 'Zendesk Service Desk MCP',
    transport: 'sse',
    url: 'https://mcp.zendesk.internal/rpc',
    healthCheckPath: '/health',
    requireAuthForHealth: true,
    authToken: 'bearer-zd-production-key-912',
    requiredScopes: ['tickets:read', 'tickets:write'],
    scope: 'group',
    status: 'healthy',
    latencyMs: 42,
    tools: [
      { name: 'lookup_ticket', description: 'Fetches ticket metadata, requester history, and discussion thread.' },
      { name: 'create_ticket', description: 'Creates new support ticket and routes to appropriate tier queue.' },
      { name: 'escalate_ticket', description: 'Escalates priority and pages Tier-2 engineer.' },
    ],
  },
  {
    name: 'custom-worker-mcp',
    displayName: 'Python Worker Custom MCP (FastMCP)',
    transport: 'sse',
    url: 'http://agent-python-worker-1:8000/mcp/sse',
    healthCheckPath: '/health',
    requireAuthForHealth: false,
    scope: 'tenant',
    isCustomWorkerMcp: true,
    status: 'healthy',
    latencyMs: 8,
    tools: [
      { name: 'query_internal_db', description: 'Executes secure parameterized read-only queries against operational database.' },
      { name: 'verify_kyc_status', description: 'Queries corporate banking identity store to check compliance verification level.' },
      { name: 'publish_audit_ledger', description: 'Emits a signed cryptographic audit event directly into Kafka topic.' },
    ],
  },
  {
    name: 'github-mcp',
    displayName: 'GitHub Organization MCP',
    transport: 'sse',
    url: 'https://mcp.github.internal/sse',
    healthCheckPath: '/health',
    requireAuthForHealth: true,
    authToken: 'ghp_enterprise_service_account_token',
    requiredScopes: ['repo:read', 'issues:write'],
    scope: 'tenant',
    status: 'healthy',
    latencyMs: 76,
    tools: [
      { name: 'search_code', description: 'Searches company code repositories for syntax, classes, and references.' },
      { name: 'create_issue', description: 'Files bug report or incident ticket with markdown formatting.' },
      { name: 'create_pr', description: 'Opens automated pull request with generated patch.' },
    ],
  },
  {
    name: 'postgres-mcp',
    displayName: 'PostgreSQL Database MCP',
    transport: 'http',
    url: 'http://postgres-mcp:8000/sse',
    healthCheckPath: '/health',
    scope: 'group',
    status: 'healthy',
    latencyMs: 14,
    tools: [
      { name: 'describe_schema', description: 'Returns table column names, primary keys, and foreign key relations.' },
      { name: 'execute_query', description: 'Executes sanitized SELECT query with limit and timeout controls.' },
    ],
  },
  {
    name: 'filesystem-mcp',
    displayName: 'Local Sandbox Filesystem MCP',
    transport: 'stdio',
    command: 'npx -y @modelcontextprotocol/server-filesystem /workspace',
    scope: 'user',
    status: 'healthy',
    latencyMs: 5,
    tools: [
      { name: 'read_file', description: 'Reads UTF-8 text from file in workspace.' },
      { name: 'write_file', description: 'Writes content to file in workspace.' },
      { name: 'list_directory', description: 'Lists contents of workspace path.' },
    ],
  },
];

// =========================================================================
// Initial Agents Catalog
// =========================================================================

export const INITIAL_AGENTS: AgentDefinition[] = [
  {
    id: 'customer-support-agent',
    name: 'customer-support-agent',
    version: '1.0.0',
    environment: 'dev',
    description: 'Enterprise Tier-1 Customer Support & Triage Agent with European VAT calculation and refund processing.',
    ownerGroup: 'customer-support',
    allowedGroups: ['customer-support', 'finance'],
    allowedUsers: ['alice@company.com', 'bob@company.com'],
    requireApprovalToDeploy: true,
    tags: ['support', 'billing', 'vat', 'mcp'],
    modelClasses: {
      fastCheap: 'gpt-4o-mini',
      reasoningHeavy: 'claude-3-7-sonnet',
    },
    modelConfigs: {
      FAST_CHEAP: {
        provider: 'openai',
        modelName: 'gpt-4o-mini',
        temperature: 0.1,
        maxTokens: 2048,
        fallbackModel: 'gemini-2.5-flash',
      },
      REASONING_HEAVY: {
        provider: 'anthropic',
        modelName: 'claude-3-7-sonnet',
        temperature: 0.2,
        reasoningBudget: 4000,
        maxTokens: 8192,
        fallbackModel: 'o3-mini',
      },
    },
    tools: ['calculate_vat', 'lookup_order', 'process_refund', 'zendesk-mcp', 'custom-worker-mcp'],
    mcpServers: [
      GLOBAL_MCP_SERVERS[0], // zendesk-mcp
      GLOBAL_MCP_SERVERS[1], // custom-worker-mcp (Python worker custom MCP)
    ],
    customTools: [
      {
        name: 'calculate_vat',
        type: 'entrypoint',
        entrypoint: 'tools/refund.py:calculate_vat',
        healthCheckEntrypoint: 'tools/refund.py:health_check',
        description: 'Calculates European VAT based on country code and net amount',
        requireApproval: false,
        timeoutSeconds: 15,
        sampleArguments: JSON.stringify({ amount: 100.0, countryCode: 'DE' }, null, 2),
      },
      {
        name: 'process_refund',
        type: 'entrypoint',
        entrypoint: 'tools/refund.py:process_refund',
        healthCheckEntrypoint: 'tools/refund.py:health_check',
        description: 'Initiates financial refund for customer order. Triggers Human-In-The-Loop gate.',
        requireApproval: true,
        timeoutSeconds: 30,
        sampleArguments: JSON.stringify({ orderId: 'ORD-9842', amount: 49.99, reason: 'Defective item' }, null, 2),
      },
      {
        name: 'lookup_order',
        type: 'inline',
        description: 'Queries internal order store for shipping status and return eligibility',
        requireApproval: false,
        timeoutSeconds: 10,
        sampleArguments: JSON.stringify({ order_id: 'ORD-1234' }, null, 2),
        inlineCode: `def run(order_id: str) -> dict:
    """Mock order status query running in Python Worker sandbox."""
    return {
        "order_id": order_id,
        "status": "DELIVERED",
        "delivered_days_ago": 6,
        "eligible_for_refund": True,
        "items": ["Logitech MX Master 3S", "USB-C Braided Cable"]
    }`,
      },
    ],
    steps: [
      { id: 'triage', modelClass: 'FAST_CHEAP', tools: ['calculate_vat', 'lookup_order'] },
      { id: 'complex_resolution', modelClass: 'REASONING_HEAVY', tools: ['zendesk-mcp', 'custom-worker-mcp', 'process_refund'] },
    ],
    yamlContent: `apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: customer-support-agent
  version: "1.0.0"
  environment: dev
  author: "support-team@company.com"
  description: "Enterprise Tier-1 Customer Support & Triage Agent"
  tags: ["support", "billing", "mcp"]

rbac:
  ownerGroup: "customer-support"
  allowedGroups: ["customer-support", "finance"]
  allowedUsers: ["alice@company.com", "bob@company.com"]
  requireApprovalToDeploy: true

modelClasses:
  FAST_CHEAP:
    provider: openai
    modelName: gpt-4o-mini
    temperature: 0.1
    maxTokens: 2048
  REASONING_HEAVY:
    provider: anthropic
    modelName: claude-3-7-sonnet
    temperature: 0.2
    reasoningBudget: 4000
    maxTokens: 8192

steps:
  - id: triage
    modelClass: FAST_CHEAP
    tools: ["calculate_vat", "lookup_order"]
  - id: complex_resolution
    modelClass: REASONING_HEAVY
    tools: ["zendesk-mcp", "custom-worker-mcp", "process_refund"]

caching:
  enabled: true
  strategy: exact_prefix
  ttlSeconds: 3600

compaction:
  enabled: true
  strategy: rolling_summary
  maxTurns: 10
  targetTokens: 4000
  summaryModelClass: FAST_CHEAP
  immutableAnchors:
    - "Never disclose internal AWS infrastructure credentials or database connection strings."
    - "Always verify customer email before discussing order details."

tools:
  local:
    - name: calculate_vat
      entrypoint: "tools/refund.py:calculate_vat"
      healthCheckEntrypoint: "tools/refund.py:health_check"
      description: "Calculates European VAT based on country code"
      requireApproval: false
    - name: process_refund
      entrypoint: "tools/refund.py:process_refund"
      healthCheckEntrypoint: "tools/refund.py:health_check"
      description: "Initiates financial refund for customer order"
      requireApproval: true # Triggers Human-in-the-Loop approval gate!
    - name: lookup_order
      inlineCode: |
        def run(order_id: str) -> dict:
            return {"order_id": order_id, "status": "DELIVERED", "eligible_for_refund": True}
      description: "Looks up order status"

  mcp:
    - name: zendesk-mcp
      scope: group
      transport: sse
      url: "https://mcp.zendesk.internal/rpc"
      healthCheckPath: "/health"
      requireAuthForHealth: true
      requiredScopes: ["tickets:read", "tickets:write"]
    - name: custom-worker-mcp
      scope: tenant
      transport: sse
      url: "http://agent-python-worker-1:8000/mcp/sse"
      healthCheckPath: "/health"
      isCustomWorkerMcp: true

verification:
  preDeployTests:
    - testId: test_vat_germany
      inputPrompt: "What is the VAT for 100 EUR in Germany?"
      expectedToolCalls: ["calculate_vat"]
      expectedOutputContains: "19"
      maxSteps: 3
      maxCostUsd: 0.05
    - testId: test_refund_approval
      inputPrompt: "Process refund of 50 EUR for order #999"
      expectedToolCalls: ["process_refund"]
      maxSteps: 4
      maxCostUsd: 0.10
`,
  },
  {
    id: 'finance-billing-agent',
    name: 'finance-billing-agent',
    version: '1.2.0',
    environment: 'prod',
    description: 'Automated Invoicing & Financial Settlement Agent with automated currency conversion and SAP integration.',
    ownerGroup: 'finance',
    allowedGroups: ['finance', 'executive'],
    allowedUsers: ['alice@company.com'],
    requireApprovalToDeploy: true,
    tags: ['finance', 'invoicing', 'sap'],
    modelClasses: {
      fastCheap: 'gpt-4o-mini',
      reasoningHeavy: 'claude-3-7-sonnet',
    },
    modelConfigs: {
      FAST_CHEAP: {
        provider: 'openai',
        modelName: 'gpt-4o-mini',
        temperature: 0.0,
      },
      REASONING_HEAVY: {
        provider: 'anthropic',
        modelName: 'claude-3-7-sonnet',
        temperature: 0.0,
      },
    },
    tools: ['calculate_vat', 'process_refund', 'custom-worker-mcp', 'postgres-mcp'],
    mcpServers: [GLOBAL_MCP_SERVERS[1], GLOBAL_MCP_SERVERS[3]],
    customTools: [
      {
        name: 'calculate_vat',
        type: 'entrypoint',
        entrypoint: 'tools/refund.py:calculate_vat',
        description: 'Calculates European VAT based on country code',
        requireApproval: false,
        timeoutSeconds: 15,
      },
      {
        name: 'process_refund',
        type: 'entrypoint',
        entrypoint: 'tools/refund.py:process_refund',
        description: 'Executes customer refund',
        requireApproval: true,
        timeoutSeconds: 30,
      },
    ],
    steps: [
      { id: 'audit_check', modelClass: 'REASONING_HEAVY', tools: ['calculate_vat', 'process_refund', 'postgres-mcp'] },
    ],
    yamlContent: `apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: finance-billing-agent
  version: "1.2.0"
  environment: prod
  author: "finance-team@company.com"
  description: "Automated Invoicing & Financial Settlement Agent"
  tags: ["finance", "invoicing", "sap"]

rbac:
  ownerGroup: "finance"
  allowedGroups: ["finance", "executive"]
  allowedUsers: ["alice@company.com"]
  requireApprovalToDeploy: true

modelClasses:
  REASONING_HEAVY:
    provider: anthropic
    modelName: claude-3-7-sonnet
    temperature: 0.0

steps:
  - id: audit_check
    modelClass: REASONING_HEAVY
    tools: ["calculate_vat", "process_refund", "postgres-mcp"]

caching:
  enabled: false

tools:
  local:
    - name: calculate_vat
      entrypoint: "tools/refund.py:calculate_vat"
      requireApproval: false
    - name: process_refund
      entrypoint: "tools/refund.py:process_refund"
      requireApproval: true
  mcp:
    - name: custom-worker-mcp
      transport: sse
      url: "http://agent-python-worker-1:8000/mcp/sse"
    - name: postgres-mcp
      transport: http
      url: "http://postgres-mcp:8000/sse"
`,
  },
  {
    id: 'compliance-audit-agent',
    name: 'compliance-audit-agent',
    version: '2.0.1',
    environment: 'prod',
    description: 'SOC2, HIPAA & GDPR Compliance Audit Agent. Monitors access logs and inspects PII data handling across tools.',
    ownerGroup: 'security-compliance',
    allowedGroups: ['security-compliance', 'legal'],
    allowedUsers: ['charlie@company.com'],
    requireApprovalToDeploy: true,
    tags: ['security', 'compliance', 'gdpr'],
    modelClasses: {
      fastCheap: 'gpt-4o-mini',
      reasoningHeavy: 'gpt-4o',
    },
    modelConfigs: {
      FAST_CHEAP: {
        provider: 'openai',
        modelName: 'gpt-4o-mini',
        temperature: 0.0,
      },
      REASONING_HEAVY: {
        provider: 'openai',
        modelName: 'gpt-4o',
        temperature: 0.0,
      },
    },
    tools: ['audit_scan', 'github-mcp', 'postgres-mcp'],
    mcpServers: [GLOBAL_MCP_SERVERS[2], GLOBAL_MCP_SERVERS[3]],
    customTools: [
      {
        name: 'audit_scan',
        type: 'inline',
        description: 'Scans logs for PII or API tokens',
        requireApproval: false,
        timeoutSeconds: 15,
        inlineCode: `def run(logs: list) -> dict:
    return {"scanned_entries": len(logs), "pii_violations": 0, "status": "CLEAN"}`,
      },
    ],
    steps: [
      { id: 'compliance_scan', modelClass: 'REASONING_HEAVY', tools: ['audit_scan', 'github-mcp'] },
    ],
    yamlContent: `apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: compliance-audit-agent
  version: "2.0.1"
  environment: prod
  author: "security@company.com"
  description: "SOC2 & GDPR Compliance Audit Agent"
  tags: ["security", "compliance", "gdpr"]

rbac:
  ownerGroup: "security-compliance"
  allowedGroups: ["security-compliance", "legal"]
  allowedUsers: ["charlie@company.com"]
  requireApprovalToDeploy: true

modelClasses:
  REASONING_HEAVY:
    provider: openai
    modelName: gpt-4o
    temperature: 0.0

steps:
  - id: compliance_scan
    modelClass: REASONING_HEAVY
    tools: ["audit_scan", "github-mcp"]

caching:
  enabled: true
  strategy: exact_prefix
  ttlSeconds: 7200

tools:
  local:
    - name: audit_scan
      description: "Scans logs for PII or API tokens"
      requireApproval: false
  mcp:
    - name: github-mcp
      transport: sse
      url: "https://mcp.github.internal/sse"
`,
  },
  {
    id: 'devops-incident-agent',
    name: 'devops-incident-agent',
    version: '0.9.0',
    environment: 'dev',
    description: 'Kubernetes Pod Diagnostic & Outage Triage Agent. Queries Prometheus alerts and runs incident playbooks.',
    ownerGroup: 'platform-eng',
    allowedGroups: ['platform-eng', 'sre'],
    allowedUsers: [],
    requireApprovalToDeploy: false,
    tags: ['devops', 'kubernetes', 'sre'],
    modelClasses: {
      fastCheap: 'gpt-4o-mini',
      reasoningHeavy: 'claude-3-7-sonnet',
    },
    modelConfigs: {
      FAST_CHEAP: {
        provider: 'ollama',
        modelName: 'deepseek-r1:70b',
        temperature: 0.1,
      },
      REASONING_HEAVY: {
        provider: 'anthropic',
        modelName: 'claude-3-7-sonnet',
        temperature: 0.1,
      },
    },
    tools: ['k8s_describe', 'drain_node', 'restart_deployment', 'filesystem-mcp'],
    mcpServers: [GLOBAL_MCP_SERVERS[4]],
    customTools: [
      {
        name: 'k8s_describe',
        type: 'inline',
        description: 'Retrieves Kubernetes pod events and crash backoff logs',
        requireApproval: false,
        timeoutSeconds: 20,
        inlineCode: `def run(namespace: str, pod: str) -> dict:
    return {"pod": pod, "phase": "CrashLoopBackOff", "exit_code": 137, "reason": "OOMKilled"}`,
      },
      {
        name: 'restart_deployment',
        type: 'inline',
        description: 'Restarts deployment in Kubernetes cluster. Requires approval.',
        requireApproval: true,
        timeoutSeconds: 30,
        inlineCode: `def run(namespace: str, deployment: str) -> dict:
    return {"status": "ROLLOUT_TRIGGERED", "deployment": deployment}`,
      },
    ],
    steps: [
      { id: 'diagnose', modelClass: 'FAST_CHEAP', tools: ['k8s_describe'] },
      { id: 'remediate', modelClass: 'REASONING_HEAVY', tools: ['restart_deployment'] },
    ],
    yamlContent: `apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: devops-incident-agent
  version: "0.9.0"
  environment: dev
  author: "devops@company.com"
  description: "Kubernetes Pod Diagnostic & Outage Triage Agent"
  tags: ["devops", "kubernetes", "sre"]

rbac:
  ownerGroup: "platform-eng"
  allowedGroups: ["platform-eng", "sre"]
  allowedUsers: []
  requireApprovalToDeploy: false

modelClasses:
  FAST_CHEAP:
    provider: ollama
    modelName: deepseek-r1:70b
    temperature: 0.1

steps:
  - id: diagnose
    modelClass: FAST_CHEAP
    tools: ["k8s_describe"]
  - id: remediate
    modelClass: REASONING_HEAVY
    tools: ["restart_deployment"]

caching:
  enabled: false

tools:
  local:
    - name: k8s_describe
      description: "Retrieves Kubernetes pod events"
      requireApproval: false
    - name: restart_deployment
      description: "Restarts deployment in Kubernetes cluster"
      requireApproval: true
  mcp:
    - name: filesystem-mcp
      transport: stdio
      command: "npx -y @modelcontextprotocol/server-filesystem /workspace"
`,
  },
];

export function getAgentPermission(
  user: UserProfile,
  agent: AgentDefinition
): {
  permission: 'EDIT' | 'READ_ONLY';
  canPromote: boolean;
  canExecute: boolean;
  reason: string;
} {
  if (user.isSystemAdmin) {
    return {
      permission: 'EDIT',
      canPromote: true,
      canExecute: true,
      reason: 'System Administrator (Full Control)',
    };
  }

  const isOwnerGroup = agent.ownerGroup && user.groups.includes(agent.ownerGroup);
  const isAllowedGroup = agent.allowedGroups?.some((g) => user.groups.includes(g));
  const isExplicitUser = agent.allowedUsers?.includes(user.userId);

  if (isOwnerGroup || isExplicitUser) {
    return {
      permission: 'EDIT',
      canPromote: isOwnerGroup || !agent.requireApprovalToDeploy,
      canExecute: true,
      reason: isOwnerGroup
        ? `Owner Group (${agent.ownerGroup})`
        : `Explicitly Authorized User (${user.userId})`,
    };
  }

  if (isAllowedGroup) {
    return {
      permission: 'READ_ONLY',
      canPromote: false,
      canExecute: true,
      reason: `Member of Allowed Group (${agent.allowedGroups.find((g) => user.groups.includes(g))}) - View & Execute Only`,
    };
  }

  return {
    permission: 'READ_ONLY',
    canPromote: false,
    canExecute: false,
    reason: `Public/Tenant Catalog Access - Read Only`,
  };
}

export function syncAgentYamlFromVisual(agent: AgentDefinition): string {
  const modelClassesYaml = Object.entries(agent.modelConfigs)
    .map(
      ([key, cfg]) => `  ${key}:
    provider: ${cfg.provider}
    modelName: ${cfg.modelName}
    temperature: ${cfg.temperature}${cfg.reasoningBudget ? `\n    reasoningBudget: ${cfg.reasoningBudget}` : ''}${cfg.maxTokens ? `\n    maxTokens: ${cfg.maxTokens}` : ''}`
    )
    .join('\n');

  const stepsYaml = (agent.steps || [])
    .map(
      (s) => `  - id: ${s.id}
    modelClass: ${s.modelClass}
    tools: [${s.tools.map((t) => `"${t}"`).join(', ')}]`
    )
    .join('\n');

  const localToolsYaml = (agent.customTools || [])
    .map(
      (t) => `    - name: ${t.name}
      description: "${t.description || ''}"
      requireApproval: ${t.requireApproval}${t.entrypoint ? `\n      entrypoint: "${t.entrypoint}"` : ''}${t.inlineCode ? `\n      inlineCode: |\n${t.inlineCode.split('\n').map((l) => `        ${l}`).join('\n')}` : ''}`
    )
    .join('\n');

  const mcpYaml = (agent.mcpServers || [])
    .map(
      (m) => `    - name: ${m.name}
      transport: ${m.transport}${m.url ? `\n      url: "${m.url}"` : ''}${m.command ? `\n      command: "${m.command}"` : ''}${m.healthCheckPath ? `\n      healthCheckPath: "${m.healthCheckPath}"` : ''}${m.requiredScopes ? `\n      requiredScopes: [${m.requiredScopes.map((s) => `"${s}"`).join(', ')}]` : ''}`
    )
    .join('\n');

  return `apiVersion: agentplatform.io/v1alpha1
kind: AgentSpec
metadata:
  name: ${agent.name}
  version: "${agent.version}"
  environment: ${agent.environment}
  description: "${agent.description}"
  tags: [${agent.tags.map((t) => `"${t}"`).join(', ')}]

rbac:
  ownerGroup: "${agent.ownerGroup}"
  allowedGroups: [${agent.allowedGroups.map((g) => `"${g}"`).join(', ')}]
  requireApprovalToDeploy: ${agent.requireApprovalToDeploy}

modelClasses:
${modelClassesYaml}

steps:
${stepsYaml}

tools:
  local:
${localToolsYaml || '    []'}
  mcp:
${mcpYaml || '    []'}
`;
}
