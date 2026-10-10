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
}

export interface ApprovalRequest {
  approvalId?: string;
  approved: boolean;
  comments?: string;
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

export interface PromoteResponse {
  status: string;
  agentName: string;
  version: string;
  deployedAt: string;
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
