export interface AgentDefinition {
  id: string;
  name: string;
  version: string;
  environment: 'dev' | 'prod';
  description: string;
  ownerGroup: string;
  allowedGroups: string[];
  allowedUsers: string[];
  requireApprovalToDeploy: boolean;
  tags: string[];
  modelClasses: {
    fastCheap: string;
    reasoningHeavy: string;
  };
  tools: string[];
  yamlContent: string;
}

export interface UserProfile {
  userId: string;
  name: string;
  email: string;
  groups: string[];
  isSystemAdmin: boolean;
}

export const USER_PROFILES: UserProfile[] = [
  {
    userId: 'alice@company.com',
    name: 'Alice Cooper',
    email: 'alice@company.com',
    groups: ['customer-support', 'finance'],
    isSystemAdmin: false,
  },
  {
    userId: 'bob@company.com',
    name: 'Bob Miller',
    email: 'bob@company.com',
    groups: ['customer-support'],
    isSystemAdmin: false,
  },
  {
    userId: 'charlie@company.com',
    name: 'Charlie Davis',
    email: 'charlie@company.com',
    groups: ['security-compliance', 'legal'],
    isSystemAdmin: false,
  },
  {
    userId: 'admin@company.com',
    name: 'System Administrator',
    email: 'admin@company.com',
    groups: ['platform-admin', 'superusers'],
    isSystemAdmin: true,
  },
];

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
    tags: ['support', 'billing', 'vat'],
    modelClasses: {
      fastCheap: 'gpt-4o-mini',
      reasoningHeavy: 'claude-3-7-sonnet',
    },
    tools: ['calculate_vat', 'lookup_order', 'process_refund'],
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
  REASONING_HEAVY:
    provider: anthropic
    modelName: claude-3-7-sonnet
    temperature: 0.2

steps:
  - id: triage
    modelClass: FAST_CHEAP
    tools: ["calculate_vat", "lookup_order"]
  - id: complex_resolution
    modelClass: REASONING_HEAVY
    tools: ["zendesk-mcp", "process_refund"]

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
      requireApproval: true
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
    tools: ['calculate_vat', 'process_refund', 'settle_invoice'],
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
    tools: ["calculate_vat", "process_refund"]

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
    tools: ['audit_scan', 'validate_pii', 'verify_retention'],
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
    tools: ["audit_scan", "validate_pii"]

caching:
  enabled: true
  strategy: exact_prefix
  ttlSeconds: 7200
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
    tools: ['k8s_describe', 'drain_node', 'restart_deployment'],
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
    provider: openai
    modelName: gpt-4o-mini
    temperature: 0.1

steps:
  - id: diagnose
    modelClass: FAST_CHEAP
    tools: ["k8s_describe"]

caching:
  enabled: false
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
