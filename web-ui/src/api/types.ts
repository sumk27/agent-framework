export interface ChatCompletionRequest {
  model: string;
  messages: Array<{ role: string; content: string }>;
  temperature?: number;
  stream?: boolean;
}

export interface ChatCompletionResponse {
  id: string;
  object: string;
  created: number;
  model: string;
  choices: Array<{
    index: number;
    message: { role: string; content: string };
    finish_reason: string | null;
  }>;
  usage?: {
    prompt_tokens: number;
    completion_tokens: number;
    total_tokens: number;
  };
}

export interface CreateRunRequest {
  prompt: string;
  sessionId?: string;
  environment?: string;
  userId?: string;
  userToken?: string;
}

export interface CreateRunResponse {
  runId: string;
  status: string;
  agentName: string;
  pollUrl: string;
  streamUrl: string;
  approvalUrl: string;
}

export interface StepCheckpoint {
  runId: string;
  stepNumber: number;
  stepName: string;
  statePayload: string;
  intermediateThoughtsJson: string;
  timestamp: string;
}

export interface RunDetailResponse {
  runId: string;
  tenantId: string;
  agentName: string;
  agentVersion: string;
  environment: string;
  status: string;
  engine: string;
  inputPrompt: string;
  outputResponse: string | null;
  totalTokens: number;
  durationMs: number;
  costUsd: number;
  startedAt: string;
  completedAt: string | null;
  checkpoints: StepCheckpoint[];
  pendingApproval?: PendingApprovalInfo | null;
  stateTree?: Record<string, any>;
}

export interface PendingApprovalInfo {
  runId: string;
  toolName: string;
  toolArguments: Record<string, any>;
  approvalSchema?: Record<string, any>;
  requestedAtMs: number;
}

export interface ApprovalRequest {
  approvalId?: string;
  approved: boolean;
  comments?: string;
  modifiedArguments?: Record<string, any>;
}

export interface StepTestRequest {
  mockInputs: Record<string, any>;
  modelClassOverride?: string;
  userToken?: string;
}

export interface StepTestResponse {
  agentName: string;
  stepId: string;
  stepType: string;
  success: boolean;
  outputContent?: string | null;
  requestedToolName?: string | null;
  toolArguments?: Record<string, any> | null;
  tokensUsed: number;
  executionLatencyMs: number;
  error?: string | null;
}

export interface DiffSummary {
  stepsAdded: number;
  stepsRemoved: number;
  stepsModified: number;
  modelChanged: boolean;
  instructionsChanged: boolean;
  toolsChanged: boolean;
  hooksChanged: boolean;
}

export interface AgentSpecDiff {
  agentName: string;
  sourceBranch: string;
  targetBranch: string;
  sourceVersion: string;
  targetVersion: string;
  hasChanges: boolean;
  diffLines: string[];
  summary: DiffSummary;
}

export interface ApprovalResponse {
  runId: string;
  status: string;
  message: string;
}

export interface DeploymentsResponse {
  agentName: string;
  prodHead: {
    version: string;
    commitSha: string;
    deployedAt: string;
  } | null;
}

export interface TenantGitRepoConfig {
  tenantId: string;
  repoId: string;
  gitUrl: string;
  defaultBranch: string;
  targetEnvironment: string;
  webhookSecret?: string;
  targetNamespace: string;
  autoPromoteOnMerge: boolean;
  specPaths: string[];
  metadata?: Record<string, string>;
  devBranch?: string;
  prodBranch?: string;
}

export interface GitOpsWebhookResult {
  success: boolean;
  tenantId: string;
  repoId: string;
  commitSha: string;
  branch: string;
  processedAgents: string[];
  errors: string[];
  message: string;
}

export interface GitSyncReport {
  success: boolean;
  branch: string;
  environment?: string;
  commitSha: string;
  agentsLoaded: number;
  agentNames: string[];
  errors: string[];
  message: string;
}

export interface PromotionRequest {
  id: string;
  tenantId: string;
  agentName: string;
  candidateBranch: string;
  candidateVersion: string;
  targetEnvironment: string;
  makerId: string;
  makerGroups: string[];
  requestedAt: string;
  status: 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'CANCELLED';
  checkerId?: string | null;
  checkerRole?: string | null;
  checkerComment?: string | null;
  reviewedAt?: string | null;
  specDiff?: string | null;
  verificationReport?: Record<string, unknown> | null;
}

export interface PromoteResponse {
  status: string;
  agentName: string;
  version?: string;
  commitSha?: string;
  releaseTag?: string;
  deployedAt?: string;
  requestId?: string;
  makerId?: string;
  message?: string;
}

export interface RebaseResponse {
  status: string;
  agentName: string;
  branch: string;
  version: string;
  newBaseVersion: string;
}

export interface ExecuteToolRequest {
  toolName: string;
  arguments?: Record<string, unknown>;
  runId?: string;
  userId?: string;
  userToken?: string;
}

export interface ExecuteToolResponse {
  toolName: string;
  status: string; // EXECUTED, DENIED, WAITING_APPROVAL
  output: unknown;
  secretsRedacted: boolean;
  auditLogs: string[];
  reason?: string | null;
  truncated?: boolean;
  scratchRef?: string | null;
}

export interface RAGSearchRequest {
  query: string;
  topK?: number;
  tenantId?: string;
  userId?: string;
  orgId?: string;
  groups?: string[];
  roles?: string[];
  isSystemAdmin?: boolean;
}

export interface RAGSearchHit {
  chunkId: string;
  documentId: string;
  content: string;
  score: number;
  matchSource: string;
  metadata: Record<string, string>;
  classificationLevel: string;
}

export interface RAGSearchResponse {
  query: string;
  totalHits: number;
  results: RAGSearchHit[];
}

export interface DocumentSyncInput {
  documentId: string;
  content: string;
  ownerGroup?: string;
  allowedGroups?: string[];
  allowedRoles?: string[];
  allowedUsers?: string[];
  classification?: string;
}

export interface RAGSyncRequest {
  pipelineId: string;
  usecase?: string;
  tenantId?: string;
  documents: DocumentSyncInput[];
}

export interface DeltaIngestionReport {
  pipelineId: string;
  totalDocumentsProcessed: number;
  chunksIndexed: number;
  unchangedDocumentsSkipped: number;
  staleChunksTombstoned: number;
  executionDurationMs: number;
  timestamp: string;
}

// =========================================================================
// Model Context Protocol (MCP) Types
// =========================================================================

export type MCPTransport = 'sse' | 'http' | 'stdio';
export type MCPScope = 'user' | 'group' | 'tenant';

export interface MCPToolInfo {
  name: string;
  description: string;
  inputSchema?: Record<string, unknown>;
}

export interface MCPDefinition {
  name: string;
  displayName?: string;
  transport: MCPTransport;
  url?: string;
  command?: string;
  healthCheckPath?: string;
  requireAuthForHealth?: boolean;
  authToken?: string;
  requiredScopes?: string[];
  scope?: MCPScope;
  isCustomWorkerMcp?: boolean;
  tools?: MCPToolInfo[];
  status?: 'healthy' | 'degraded' | 'offline' | 'untested';
  latencyMs?: number;
  lastChecked?: string;
}

// =========================================================================
// Python Worker Custom Tools
// =========================================================================

export interface PythonWorkerToolDef {
  name: string;
  type: 'inline' | 'entrypoint';
  entrypoint?: string;
  inlineCode?: string;
  healthCheckEntrypoint?: string;
  description: string;
  requireApproval: boolean; // Triggers Human-In-The-Loop gate
  timeoutSeconds: number;
  sampleArguments?: string;
}

export interface WorkerToolExecuteRequest {
  name: string;
  entrypoint?: string;
  inline_code?: string;
  arguments: Record<string, unknown>;
  timeout_seconds?: number;
  base_dir?: string;
}

export interface WorkerToolExecuteResponse {
  success: boolean;
  output: unknown;
  error?: string | null;
  durationMs: number;
}

export interface WorkerToolHealthRequest {
  name: string;
  health_check_entrypoint: string;
  base_dir?: string;
}

export interface WorkerToolHealthResponse {
  name: string;
  type: string;
  healthy: boolean;
  statusCode: number;
  details?: unknown;
  error?: string | null;
}

// =========================================================================
// Multi-Provider AI Model Registry Types
// =========================================================================

export type ModelProviderId =
  | 'openai'
  | 'anthropic'
  | 'google'
  | 'ollama'
  | 'bedrock'
  | 'azure';

export interface ModelDescriptor {
  id: string;
  name: string;
  contextWindow: number;
  pricing: string;
  category: 'fast' | 'reasoning' | 'flagship';
}

export interface ModelProviderConfig {
  id: ModelProviderId;
  name: string;
  description: string;
  apiKey?: string;
  baseUrl?: string;
  organizationId?: string;
  region?: string;
  isConfigured: boolean;
  status: 'online' | 'unconfigured' | 'error';
  latencyMs?: number;
  models: ModelDescriptor[];
}

export interface AgentModelClassConfig {
  provider: ModelProviderId;
  modelName: string;
  temperature: number;
  maxTokens?: number;
  reasoningBudget?: number;
  topP?: number;
  fallbackModel?: string;
}

// =========================================================================
// Universal Resource Governance & Hierarchical RBAC Types
// =========================================================================

export interface ResourceArnDto {
  partition: string;
  tenantId: string;
  service: string;
  resourceType: string;
  resourcePath: string;
}

export interface ResourceAclDto {
  primaryOwner: string;
  ownerGroup?: string | null;
  groupRules: Array<{ groupPath: string; allowedActions: string[]; role: string }>;
  userRules: Array<{ userId: string; allowedActions: string[]; role: string }>;
  inheritParentAcl: boolean;
  explicitDenyActions: string[];
}

export interface ResourceObjectDto {
  arn: ResourceArnDto | string;
  type: string;
  name: string;
  parentArn?: ResourceArnDto | string | null;
  acl: ResourceAclDto;
  spec: Record<string, unknown>;
  tags: Record<string, string>;
  createdAt?: string;
  updatedAt?: string;
}

export interface EvaluateAuthRequest {
  userId: string;
  tenantId: string;
  groups: string[];
  isSystemAdmin: boolean;
  agentArn?: string;
  agentAllowedActions?: string[];
  agentAllowedResources?: string[];
  targetArn: string;
  action: string;
}

export interface EvaluateAuthResponse {
  allowed: boolean;
  reason: string;
  matchedRule?: string | null;
}

// =========================================================================
// Authentication & Enterprise Identity Management Types
// =========================================================================

export interface AuthProviderInfo {
  providerId: string;
  displayName: string;
  configured: boolean;
}

export interface UserAccount {
  userId: string;
  tenantId: string;
  email: string;
  name: string;
  avatarUrl?: string | null;
  provider: string;
  groups: string[];
  isSystemAdmin: boolean;
  status: 'ACTIVE' | 'SUSPENDED';
  createdAt?: string;
  lastLoginAt?: string;
}

export interface AuthResponse {
  token: string;
  tokenType: string;
  expiresInSeconds: number;
  user: UserAccount;
}

export interface AuthorizationUrlResponse {
  providerId: string;
  authorizationUrl: string;
  state: string;
}

export interface TokenExchangeRequest {
  credential: string;
  redirectUri?: string;
  tenantId?: string;
}

// =========================================================================
// Enterprise Notification Types
// =========================================================================

export type NotificationChannelType = 'SLACK' | 'TEAMS' | 'EMAIL' | 'WEBHOOK' | 'PAGERDUTY' | 'CUSTOM';

export interface NotificationChannelDef {
  id: string;
  name: string;
  tenantId: string;
  type: NotificationChannelType;
  endpoint: string;
  ownerGroup?: string | null;
  isDefault: boolean;
  subscribedEvents: string[];
  headers?: Record<string, string>;
  enabled: boolean;
  createdAt: string;
}

export interface NotificationTestResponse {
  channel: string;
  success: boolean;
  status: string;
  message: string;
}

// =========================================================================
// Open Standard Skills & Plugins Types (Mode 1 & Mode 2 Duality)
// =========================================================================

export interface SkillDef {
  name: string;
  description: string;
  instructions: string;
  tools: string[];
  triggers?: any[];
  modelClass?: string | null;
  scripts?: Record<string, string>;
  references?: Record<string, string>;
  tags: string[];
  version: string;
  author?: string | null;
  pluginName?: string | null;
  parametersSchema?: Record<string, any>;
}

export interface AgentCompilationOptions {
  environment?: string;
  ownerGroup?: string;
  modelProvider?: string;
  modelName?: string;
  temperature?: number;
  maxTokens?: number;
  additionalTriggers?: any[];
  additionalSinks?: any[];
  executionMode?: string;
}

export interface ImportSkillRequest {
  content: string;
  name?: string;
  pluginName?: string;
}




