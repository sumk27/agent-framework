import {
  ChatCompletionRequest,
  ChatCompletionResponse,
  CreateRunRequest,
  CreateRunResponse,
  RunDetailResponse,
  ApprovalRequest,
  ApprovalResponse,
  DeploymentsResponse,
  PromoteResponse,
  RebaseResponse,
  ExecuteToolRequest,
  ExecuteToolResponse,
  RAGSearchRequest,
  RAGSearchResponse,
  RAGSyncRequest,
  DeltaIngestionReport,
} from './types';

const BASE_URL = ''; // Uses Vite proxy or Nginx proxy (/v1/...)

export class ApiClient {
  static async createChatCompletion(
    req: ChatCompletionRequest,
    sessionId?: string
  ): Promise<ChatCompletionResponse> {
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
    };
    if (sessionId) {
      headers['X-Session-ID'] = sessionId;
    }
    const res = await fetch(`${BASE_URL}/v1/chat/completions`, {
      method: 'POST',
      headers,
      body: JSON.stringify(req),
    });
    if (!res.ok) {
      const err = await res.text();
      throw new Error(`Chat completion failed (${res.status}): ${err}`);
    }
    return res.json();
  }

  static streamAgent(
    name: string,
    prompt: string,
    sessionId: string | undefined,
    callbacks: {
      onStatus?: (data: { state: string; agent: string }) => void;
      onToken?: (token: string) => void;
      onDone?: (data: { status: string; sessionId: string }) => void;
      onError?: (err: unknown) => void;
    }
  ): () => void {
    const url = new URL(`${window.location.origin}/v1/agents/${name}/stream`);
    url.searchParams.set('prompt', prompt);
    if (sessionId) {
      url.searchParams.set('sessionId', sessionId);
    }

    const eventSource = new EventSource(url.toString());

    eventSource.addEventListener('status', (e) => {
      try {
        const data = JSON.parse(e.data);
        callbacks.onStatus?.(data);
      } catch (err) {
        console.error('Error parsing status event', err);
      }
    });

    eventSource.addEventListener('token', (e) => {
      try {
        const data = JSON.parse(e.data);
        callbacks.onToken?.(data.chunk);
      } catch (err) {
        console.error('Error parsing token event', err);
      }
    });

    eventSource.addEventListener('done', (e) => {
      try {
        const data = JSON.parse(e.data);
        callbacks.onDone?.(data);
      } catch (err) {
        console.error('Error parsing done event', err);
      }
      eventSource.close();
    });

    eventSource.onerror = (err) => {
      callbacks.onError?.(err);
      eventSource.close();
    };

    return () => {
      eventSource.close();
    };
  }

  static async deployToDev(
    agentName: string,
    branch: string,
    yamlContent: string
  ): Promise<{ status: string; agentName: string; branch: string; version: string; baseVersion: string }> {
    const res = await fetch(`${BASE_URL}/v1/agents/${agentName}/dev?branch=${encodeURIComponent(branch)}`, {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body: yamlContent,
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({ message: res.statusText }));
      throw new Error(err.message || 'Spec parsing / Dev deploy failed');
    }
    return res.json();
  }

  static async promoteToProd(agentName: string, branch: string): Promise<PromoteResponse> {
    const res = await fetch(`${BASE_URL}/v1/agents/${agentName}/promote?branch=${encodeURIComponent(branch)}`, {
      method: 'POST',
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({ message: res.statusText }));
      const msg = err.message || (err.error ? `${err.error}: ${JSON.stringify(err.report || '')}` : 'Promotion failed');
      throw new Error(msg);
    }
    return res.json();
  }

  static async rebaseDev(agentName: string, branch: string): Promise<RebaseResponse> {
    const res = await fetch(`${BASE_URL}/v1/agents/${agentName}/rebase?branch=${encodeURIComponent(branch)}`, {
      method: 'POST',
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({ message: res.statusText }));
      throw new Error(err.message || 'Rebase failed');
    }
    return res.json();
  }

  static async getDeployments(agentName: string): Promise<DeploymentsResponse> {
    const res = await fetch(`${BASE_URL}/v1/agents/${agentName}/deployments`);
    if (!res.ok) {
      throw new Error(`Failed to load deployments (${res.status})`);
    }
    return res.json();
  }

  static async createAsyncRun(agentName: string, req: CreateRunRequest): Promise<CreateRunResponse> {
    const res = await fetch(`${BASE_URL}/v1/agents/${agentName}/runs`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(req),
    });
    if (!res.ok) {
      const err = await res.text();
      throw new Error(`Failed to create async run (${res.status}): ${err}`);
    }
    return res.json();
  }

  static async getRunDetails(runId: string): Promise<RunDetailResponse> {
    const res = await fetch(`${BASE_URL}/v1/runs/${runId}`);
    if (!res.ok) {
      throw new Error(`Failed to fetch run details (${res.status})`);
    }
    return res.json();
  }

  static async submitApproval(runId: string, req: ApprovalRequest): Promise<ApprovalResponse> {
    const res = await fetch(`${BASE_URL}/v1/runs/${runId}/approve`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(req),
    });
    if (!res.ok) {
      const err = await res.text();
      throw new Error(`Approval submission failed (${res.status}): ${err}`);
    }
    return res.json();
  }

  static streamRunEvents(
    runId: string,
    callbacks: {
      onStatus?: (status: unknown) => void;
      onCheckpoint?: (checkpoint: unknown) => void;
      onDone?: (data: { runId: string; status: string }) => void;
      onError?: (err: unknown) => void;
    }
  ): () => void {
    const url = new URL(`${window.location.origin}/v1/runs/${runId}/events`);
    const eventSource = new EventSource(url.toString());

    eventSource.addEventListener('status', (e) => {
      try {
        callbacks.onStatus?.(JSON.parse(e.data));
      } catch (err) {
        console.error('Error parsing run status', err);
      }
    });

    eventSource.addEventListener('checkpoint', (e) => {
      try {
        callbacks.onCheckpoint?.(JSON.parse(e.data));
      } catch (err) {
        console.error('Error parsing checkpoint', err);
      }
    });

    eventSource.addEventListener('done', (e) => {
      try {
        callbacks.onDone?.(JSON.parse(e.data));
      } catch (err) {
        console.error('Error parsing done', err);
      }
      eventSource.close();
    });

    eventSource.onerror = (err) => {
      callbacks.onError?.(err);
      eventSource.close();
    };

    return () => {
      eventSource.close();
    };
  }

  static async executeTool(agentName: string, req: ExecuteToolRequest): Promise<ExecuteToolResponse> {
    const res = await fetch(`${BASE_URL}/v1/agents/${agentName}/tools/execute`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(req),
    });
    if (!res.ok && res.status !== 403 && res.status !== 202) {
      throw new Error(`Tool execution failed (${res.status})`);
    }
    return res.json();
  }

  static async searchRAG(req: RAGSearchRequest): Promise<RAGSearchResponse> {
    const res = await fetch(`${BASE_URL}/v1/rag/search`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(req),
    });
    if (!res.ok) {
      throw new Error(`RAG search failed (${res.status})`);
    }
    return res.json();
  }

  static async syncRAG(req: RAGSyncRequest): Promise<DeltaIngestionReport> {
    const res = await fetch(`${BASE_URL}/v1/rag/sync`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(req),
    });
    if (!res.ok) {
      throw new Error(`RAG delta sync failed (${res.status})`);
    }
    return res.json();
  }

  static async checkClusterHealth(): Promise<{ status: string }> {
    const res = await fetch(`${BASE_URL}/health`);
    if (!res.ok) {
      return { status: 'DEGRADED' };
    }
    return res.json().catch(() => ({ status: 'UP' }));
  }
}
