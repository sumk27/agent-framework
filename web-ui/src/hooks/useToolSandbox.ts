import { useState, useCallback } from 'react';
import { ApiClient } from '../api/client';
import { MCPDefinition, PythonWorkerToolDef } from '../api/types';
import { useToast } from '../components/Toast';

export interface SandboxExecutionResult {
  success: boolean;
  output: unknown;
  error?: string | null;
  durationMs: number;
}

export function useToolSandbox() {
  const { toast } = useToast();
  const [probingMcp, setProbingMcp] = useState<string | null>(null);
  const [mcpProbeResults, setMcpProbeResults] = useState<
    Record<string, { healthy: boolean; latencyMs: number; details?: unknown }>
  >({});
  const [runningSandbox, setRunningSandbox] = useState(false);
  const [sandboxResult, setSandboxResult] = useState<SandboxExecutionResult | null>(null);

  const probeMcpHealth = useCallback(
    async (mcp: MCPDefinition) => {
      setProbingMcp(mcp.name);
      try {
        const res = await ApiClient.probeMcpHealth(mcp);
        setMcpProbeResults((prev) => ({
          ...prev,
          [mcp.name]: { healthy: res.healthy, latencyMs: res.latencyMs, details: res.details },
        }));
        toast({
          type: res.healthy ? 'success' : 'error',
          title: res.healthy ? 'MCP Server Healthy' : 'MCP Probe Failed',
          description: `${mcp.displayName || mcp.name} responded in ${res.latencyMs}ms.`,
        });
        return res;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Probe Error',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setProbingMcp(null);
      }
    },
    [toast]
  );

  const executeSandboxTool = useCallback(
    async (tool: PythonWorkerToolDef, rawArgs: string) => {
      setRunningSandbox(true);
      setSandboxResult(null);
      try {
        let parsedArgs: Record<string, unknown> = {};
        if (rawArgs.trim()) {
          try {
            parsedArgs = JSON.parse(rawArgs);
          } catch {
            toast({ type: 'error', title: 'Invalid JSON', description: 'Arguments must be valid JSON.' });
            setRunningSandbox(false);
            return null;
          }
        }

        const res = await ApiClient.executeWorkerTool({
          name: tool.name,
          entrypoint: tool.type === 'entrypoint' ? tool.entrypoint : undefined,
          inline_code: tool.type === 'inline' ? tool.inlineCode : undefined,
          arguments: parsedArgs,
          timeout_seconds: tool.timeoutSeconds || 15,
        });

        setSandboxResult(res);
        if (res.success) {
          toast({
            type: 'success',
            title: 'Execution Succeeded',
            description: `Finished in ${res.durationMs}ms in worker sandbox.`,
          });
        } else {
          toast({
            type: 'error',
            title: 'Execution Failed',
            description: res.error || 'Execution encountered an error.',
          });
        }
        return res;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Worker Error',
          description: err instanceof Error ? err.message : String(err),
        });
        return null;
      } finally {
        setRunningSandbox(false);
      }
    },
    [toast]
  );

  return {
    probingMcp,
    mcpProbeResults,
    probeMcpHealth,
    runningSandbox,
    sandboxResult,
    executeSandboxTool,
    clearSandboxResult: () => setSandboxResult(null),
  };
}
