import React, { useState } from 'react';
import {
  Wrench,
  Terminal,
  Send,
  RotateCcw,
  ShieldCheck,
  Play,
} from 'lucide-react';
import { AgentDefinition } from '../api/agents';
import { ApiClient } from '../api/client';
import { ExecuteToolResponse } from '../api/types';
import { useToast } from '../components/Toast';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Badge } from '../components/ui/Badge';
import { cn } from '../lib/utils';

interface RunTestbenchViewProps {
  agent: AgentDefinition;
}

export const RunTestbenchView: React.FC<RunTestbenchViewProps> = ({ agent }) => {
  const { toast } = useToast();

  // Quick Prompt Testbench State
  const [prompt, setPrompt] = useState('Calculate VAT for order #9021');
  const [promptLoading, setPromptLoading] = useState(false);
  const [promptResult, setPromptResult] = useState<string | null>(null);

  // Tool Sandbox State
  const [toolName, setToolName] = useState(agent.tools[0] || 'calculate_vat');
  const [toolArgs, setToolArgs] = useState('{\n  "amount": 100.0,\n  "countryCode": "DE"\n}');
  const [toolLoading, setToolLoading] = useState(false);
  const [toolResult, setToolResult] = useState<ExecuteToolResponse | null>(null);

  const handlePromptSubmit = async () => {
    if (!prompt.trim()) return;
    setPromptLoading(true);
    setPromptResult(null);
    try {
      const res = await ApiClient.createChatCompletion({
        model: agent.name,
        messages: [{ role: 'user', content: prompt }],
      });
      setPromptResult(res.choices[0]?.message.content || 'Completed');
      toast({ type: 'success', title: 'Inference Complete', description: 'Agent responded successfully.' });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Execution Error',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setPromptLoading(false);
    }
  };

  const handleExecuteTool = async () => {
    setToolLoading(true);
    setToolResult(null);
    try {
      let parsedArgs: Record<string, unknown> = {};
      if (toolArgs.trim()) {
        parsedArgs = JSON.parse(toolArgs);
      }
      const res = await ApiClient.executeTool(agent.name, {
        toolName,
        arguments: parsedArgs,
      });
      setToolResult(res);
      toast({
        type: res.status === 'DENIED' ? 'error' : res.status === 'WAITING_APPROVAL' ? 'info' : 'success',
        title: `Tool ${res.status}`,
        description: `Tool [${toolName}] returned status: ${res.status}`,
      });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Tool Execution Error',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setToolLoading(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* Quick Inference Testbench (5 cols) */}
        <div className="lg:col-span-5 space-y-4">
          <Card className="p-4 space-y-4">
            <div className="flex items-center justify-between pb-3 border-b border-zinc-800/60">
              <div className="flex items-center gap-2">
                <Terminal className="w-4 h-4 text-emerald-400" />
                <h3 className="text-xs font-semibold text-zinc-100 uppercase tracking-wider">
                  Ad-Hoc Inference Test
                </h3>
              </div>
              <span className="text-[11px] font-mono text-zinc-500">POST /v1/chat/completions</span>
            </div>

            <div className="space-y-2">
              <label className="block text-[11px] font-medium text-zinc-400">
                User Prompt Input
              </label>
              <textarea
                value={prompt}
                onChange={(e) => setPrompt(e.target.value)}
                rows={4}
                placeholder="Enter prompt to test single-turn completion..."
                className="w-full bg-zinc-950 border border-zinc-800/80 rounded-lg p-3 text-xs text-zinc-200 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-zinc-400 font-sans resize-none"
              />
            </div>

            <Button
              variant="primary"
              size="sm"
              loading={promptLoading}
              disabled={promptLoading || !prompt.trim()}
              onClick={handlePromptSubmit}
              icon={<Send className="w-3.5 h-3.5" />}
              className="w-full justify-center"
            >
              Run Prompt Inference
            </Button>

            {promptResult && (
              <div className="mt-3 space-y-2 pt-3 border-t border-zinc-800/60">
                <div className="flex items-center justify-between text-[11px] text-zinc-400">
                  <span>Model Response:</span>
                  <span className="text-zinc-500 font-mono">Status: 200 OK</span>
                </div>
                <div className="p-3 bg-zinc-950 border border-zinc-800/80 rounded-lg text-xs font-mono text-zinc-300 whitespace-pre-wrap leading-relaxed max-h-64 overflow-y-auto">
                  {promptResult}
                </div>
              </div>
            )}
          </Card>
        </div>

        {/* Live Python Worker Tool Sandbox (7 cols) */}
        <div className="lg:col-span-7 space-y-4">
          <Card className="p-4 space-y-4">
            <div className="flex items-center justify-between pb-3 border-b border-zinc-800/60">
              <div className="flex items-center gap-2">
                <Wrench className="w-4 h-4 text-sky-400" />
                <h3 className="text-xs font-semibold text-zinc-100 uppercase tracking-wider">
                  Worker Tool Execution Sandbox
                </h3>
              </div>
              <span className="text-[11px] font-mono text-zinc-500">POST /v1/agents/{agent.name}/tools/execute</span>
            </div>

            <div className="space-y-2">
              <label className="block text-[11px] font-medium text-zinc-400">
                Select Bound Agent Tool
              </label>
              <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
                {agent.tools.map((t) => (
                  <button
                    key={t}
                    type="button"
                    onClick={() => {
                      setToolName(t);
                      if (t.includes('vat')) {
                        setToolArgs('{\n  "amount": 100.0,\n  "countryCode": "DE"\n}');
                      } else if (t.includes('refund')) {
                        setToolArgs('{\n  "orderId": "ORD-9912",\n  "amount": 49.99,\n  "reason": "customer return"\n}');
                      } else {
                        setToolArgs('{\n  "target": "cluster-default"\n}');
                      }
                    }}
                    className={cn(
                      'p-2 text-xs rounded-lg border text-left transition',
                      toolName === t
                        ? 'bg-zinc-800/90 border-zinc-600 text-zinc-100 shadow-xs'
                        : 'bg-zinc-950/60 border-zinc-800/80 text-zinc-400 hover:border-zinc-700 hover:text-zinc-200'
                    )}
                  >
                    <p className="font-mono text-xs truncate font-medium">{t}</p>
                    <p className="text-[10px] text-zinc-500 mt-0.5">Click to configure</p>
                  </button>
                ))}
              </div>
            </div>

            <div className="space-y-1.5">
              <div className="flex items-center justify-between">
                <label className="text-[11px] font-medium text-zinc-400">
                  Tool Arguments (JSON Payload)
                </label>
                <button
                  type="button"
                  onClick={() => setToolArgs('{}')}
                  className="text-[10px] text-zinc-500 hover:text-zinc-300 font-mono flex items-center gap-1"
                >
                  <RotateCcw className="w-3 h-3" /> Reset
                </button>
              </div>
              <textarea
                value={toolArgs}
                onChange={(e) => setToolArgs(e.target.value)}
                rows={5}
                className="w-full bg-zinc-950 text-zinc-200 font-mono text-xs p-3 rounded-lg border border-zinc-800/80 focus-visible:ring-1 focus-visible:ring-zinc-400 focus:outline-none resize-none leading-relaxed"
                spellCheck={false}
              />
            </div>

            <Button
              variant="secondary"
              size="sm"
              loading={toolLoading}
              disabled={toolLoading}
              onClick={handleExecuteTool}
              icon={<Play className="w-3.5 h-3.5 text-sky-400" />}
              className="w-full justify-center"
            >
              {toolLoading ? 'Executing via Python Worker...' : `Execute [${toolName}] in Sandbox`}
            </Button>

            {/* Tool Output & Redaction Inspector */}
            {toolResult && (
              <div className="mt-3 p-3 bg-zinc-950 border border-zinc-800/80 rounded-lg space-y-3">
                <div className="flex items-center justify-between text-xs">
                  <span className="font-mono font-medium text-zinc-200">{toolResult.toolName}</span>
                  <Badge
                    variant={
                      toolResult.status === 'EXECUTED'
                        ? 'success'
                        : toolResult.status === 'WAITING_APPROVAL'
                        ? 'warning'
                        : 'error'
                    }
                    size="xs"
                  >
                    {toolResult.status}
                  </Badge>
                </div>

                <div>
                  <span className="text-[11px] text-zinc-500 block mb-1">Execution Payload:</span>
                  <pre className="p-3 rounded-md bg-zinc-900 border border-zinc-800 text-zinc-200 font-mono text-[11px] overflow-x-auto max-h-48">
                    {typeof toolResult.output === 'object'
                      ? JSON.stringify(toolResult.output, null, 2)
                      : String(toolResult.output)}
                  </pre>
                </div>

                {toolResult.truncated && toolResult.scratchRef && (
                  <div className="p-2 rounded-md bg-amber-950/20 border border-amber-800/40 flex items-center justify-between gap-2 text-[11px] text-amber-300">
                    <span className="flex items-center gap-1.5">
                      <span className="w-1.5 h-1.5 rounded-full bg-amber-400 animate-pulse" />
                      Output truncated &amp; spilled to scratch storage.
                    </span>
                    <span className="font-mono text-xs bg-amber-950/60 px-1.5 py-0.5 rounded border border-amber-800/60">
                      {toolResult.scratchRef}
                    </span>
                  </div>
                )}

                <div className="flex items-center justify-between text-[11px] pt-2 border-t border-zinc-900 text-zinc-400">
                  <span className="flex items-center gap-1.5">
                    <ShieldCheck className="w-3.5 h-3.5 text-zinc-500" />
                    Security &amp; Secret Scrubbing:
                  </span>
                  <span className={toolResult.secretsRedacted ? 'text-amber-400 font-medium' : 'text-zinc-400 font-mono'}>
                    {toolResult.secretsRedacted ? 'Secrets Redacted' : 'Clean (No Secrets Detected)'}
                  </span>
                </div>
              </div>
            )}
          </Card>
        </div>
      </div>
    </div>
  );
};
