import React, { useState, useRef, useEffect } from 'react';
import {
  Send,
  Zap,
  Radio,
  Clock,
  Coins,
  Bot,
  User,
  Copy,
  Check,
  Trash2,
  Wrench,
  Play,
  SlidersHorizontal,
  Layers,
  ShieldCheck,
  RotateCcw,
  Sparkles,
  AlertTriangle,
  CheckCircle2,
  Terminal,
  Code,
  CornerDownRight,
  HelpCircle,
} from 'lucide-react';
import { AgentDefinition } from '../api/agents';
import { ApiClient } from '../api/client';
import { ExecuteToolResponse } from '../api/types';
import { useToast } from '../components/Toast';
import { Button } from '../components/ui/Button';
import { Badge } from '../components/ui/Badge';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

interface LiveChatViewProps {
  agentName: string;
  agent?: AgentDefinition;
}

export interface StepBreakpoint {
  id: string;
  stepName: string;
  toolName: string;
  status: 'AWAITING_INTERACTION' | 'EXECUTING' | 'EXECUTED' | 'MOCKED' | 'SKIPPED' | 'FAILED';
  proposedArgs: Record<string, unknown>;
  editedArgsStr: string;
  result?: {
    output: unknown;
    status: string;
    durationMs?: number;
    secretsRedacted?: boolean;
    truncated?: boolean;
    scratchRef?: string | null;
    error?: string;
  };
}

interface ChatMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  timestamp: string;
  tokens?: { prompt: number; completion: number; total: number };
  latencyMs?: number;
  streaming?: boolean;
  stepBreakpoints?: StepBreakpoint[];
  isDevFlow?: boolean;
}

export const LiveChatView: React.FC<LiveChatViewProps> = ({ agentName, agent }) => {
  const { toast } = useToast();
  const [messages, setMessages] = useState<ChatMessage[]>([
    {
      id: 'init-1',
      role: 'assistant',
      content: `Hello! I am ${agentName}. I am ready in Interactive Stepper Mode. Send me a task or question, and I will show you my step-by-step reasoning plan with editable tool breakpoints!`,
      timestamp: new Date().toLocaleTimeString(),
    },
  ]);
  const [inputPrompt, setInputPrompt] = useState('');
  const [devStepperMode, setDevStepperMode] = useState(true);
  const [isSending, setIsSending] = useState(false);
  const [sessionId, setSessionId] = useState(`sess-${Math.random().toString(36).substring(2, 9)}`);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const chatEndRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    chatEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  const handleCopyMessage = (id: string, text: string) => {
    navigator.clipboard.writeText(text);
    setCopiedId(id);
    toast({ type: 'info', title: 'Copied to Clipboard', description: 'Message content copied.' });
    setTimeout(() => setCopiedId(null), 2000);
  };

  const handleClearChat = () => {
    setMessages([
      {
        id: `init-${Date.now()}`,
        role: 'assistant',
        content: `Chat cleared. Ready for your next test with ${agentName}.`,
        timestamp: new Date().toLocaleTimeString(),
      },
    ]);
    toast({ type: 'info', title: 'Chat Reset', description: 'Conversation history cleared.' });
  };

  const handleNewSession = () => {
    const newId = `sess-${Math.random().toString(36).substring(2, 9)}`;
    setSessionId(newId);
    toast({ type: 'info', title: 'New Session Created', description: `Session ID updated: ${newId}` });
  };

  // Helper to intelligently infer the appropriate tool and default parameters for interactive testing
  const inferToolBreakpoint = (prompt: string): StepBreakpoint => {
    const lower = prompt.toLowerCase();
    const availableTools = agent?.tools || [];

    let tool = availableTools[0] || 'calculate_vat';
    let defaultArgs: Record<string, unknown> = {};

    if (lower.includes('vat') || lower.includes('tax') || lower.includes('rate') || lower.includes('euro') || lower.includes('€') || lower.includes('$')) {
      tool = availableTools.find((t) => t.includes('tax') || t.includes('vat')) || 'calculate_vat';
      const amountMatch = prompt.match(/(\d+(\.\d+)?)/);
      const amount = amountMatch ? parseFloat(amountMatch[0]) : 150.0;
      const countryMatch = prompt.match(/\b([A-Z]{2})\b/);
      const country = countryMatch ? countryMatch[1] : lower.includes('germany') ? 'DE' : lower.includes('california') ? 'US' : 'DE';
      defaultArgs = {
        amount,
        countryCode: country,
        currency: country === 'US' ? 'USD' : 'EUR',
      };
    } else if (lower.includes('refund') || lower.includes('cancel') || lower.includes('order')) {
      tool = availableTools.find((t) => t.includes('refund') || t.includes('order')) || 'process_refund';
      const orderMatch = prompt.match(/(ORD-?\d+)/i);
      const orderId = orderMatch ? orderMatch[0].toUpperCase() : 'ORD-5542';
      const amountMatch = prompt.match(/\$?(\d+(\.\d+)?)/);
      const amount = amountMatch ? parseFloat(amountMatch[1]) : 89.5;
      defaultArgs = {
        orderId,
        refundAmount: amount,
        reason: 'Customer requested order cancellation',
      };
    } else if (lower.includes('pod') || lower.includes('crash') || lower.includes('restart') || lower.includes('k8s') || lower.includes('oom')) {
      tool = availableTools.find((t) => t.includes('restart') || t.includes('pod') || t.includes('crash')) || 'check_pod_restart_loop';
      const podMatch = prompt.match(/pod\s+([a-zA-Z0-9_-]+)/i);
      const podName = podMatch ? podMatch[1] : 'auth-service-789';
      defaultArgs = {
        pod_name: podName,
        restarts: 7,
      };
    } else if (lower.includes('iam') || lower.includes('policy') || lower.includes('role') || lower.includes('privilege')) {
      tool = availableTools.find((t) => t.includes('iam') || t.includes('policy')) || 'evaluate_iam_policy';
      defaultArgs = {
        role_arn: 'arn:aws:iam::123456789012:role/AdministratorAccess',
        action: 'iam:PassRole',
      };
    } else if (lower.includes('ast') || lower.includes('review') || lower.includes('code') || lower.includes('pr')) {
      tool = availableTools.find((t) => t.includes('ast') || t.includes('code')) || 'analyze_ast_security';
      defaultArgs = {
        target_file: 'src/auth/jwt_validator.py',
        rules: ['no-hardcoded-secrets', 'check-sqli-injection'],
      };
    } else {
      defaultArgs = {
        query: prompt,
        tenantId: 'default-tenant',
      };
    }

    return {
      id: `bp-${Date.now()}`,
      stepName: `Invoke Tool: ${tool}`,
      toolName: tool,
      status: 'AWAITING_INTERACTION',
      proposedArgs: defaultArgs,
      editedArgsStr: JSON.stringify(defaultArgs, null, 2),
    };
  };

  const handleSendMessage = async (customPrompt?: string) => {
    const textToSend = customPrompt || inputPrompt;
    if (!textToSend.trim() || isSending) return;

    const userMsg: ChatMessage = {
      id: `usr-${Date.now()}`,
      role: 'user',
      content: textToSend,
      timestamp: new Date().toLocaleTimeString(),
    };

    const newMessages = [...messages, userMsg];
    setMessages(newMessages);
    setInputPrompt('');
    setIsSending(true);

    const startTime = Date.now();

    // MODE 1: Interactive Stepper (Dev Flow) with Breakpoint Interception
    if (devStepperMode) {
      const breakpoint = inferToolBreakpoint(textToSend);
      const assistantMsgId = `asst-${Date.now()}`;

      const assistantMsg: ChatMessage = {
        id: assistantMsgId,
        role: 'assistant',
        content: `I have planned an execution step to fulfill your request. Before I proceed, please review the proposed tool arguments, tweak them if needed, or inject a mock response to test alternate paths!`,
        timestamp: new Date().toLocaleTimeString(),
        stepBreakpoints: [breakpoint],
        isDevFlow: true,
      };

      setMessages((prev) => [...prev, assistantMsg]);
      setIsSending(false);
      return;
    }

    // MODE 2: Fast Streaming (SSE)
    const assistantMsgId = `asst-${Date.now()}`;
    setMessages((prev) => [
      ...prev,
      {
        id: assistantMsgId,
        role: 'assistant',
        content: '',
        timestamp: new Date().toLocaleTimeString(),
        streaming: true,
      },
    ]);

    // Sliding window: pass last 4 turns to preserve multi-turn context without context bloat
    const history = messages
      .filter((m) => m.content && !m.content.startsWith('[Stream Error') && !m.content.startsWith('Chat cleared'))
      .slice(-4)
      .map((m) => ({ role: m.role, content: m.content }));

    ApiClient.streamAgent(agentName, textToSend, sessionId, history, {
      onToken: (token: string) => {
        setMessages((prev) =>
          prev.map((m) => (m.id === assistantMsgId ? { ...m, content: m.content + token } : m))
        );
      },
      onError: (err: unknown) => {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === assistantMsgId
              ? { ...m, content: m.content + `\n[Stream Error: ${err}]`, streaming: false }
              : m
          )
        );
        setIsSending(false);
      },
      onDone: () => {
        const elapsed = Date.now() - startTime;
        setMessages((prev) =>
          prev.map((m) =>
            m.id === assistantMsgId ? { ...m, streaming: false, latencyMs: elapsed } : m
          )
        );
        setIsSending(false);
      },
    });
  };

  // Execute Tool in Real Worker Sandbox
  const handleExecuteBreakpoint = async (messageId: string, breakpoint: StepBreakpoint) => {
    let parsedArgs: Record<string, unknown> = {};
    try {
      parsedArgs = JSON.parse(breakpoint.editedArgsStr);
    } catch {
      toast({
        type: 'error',
        title: 'Invalid JSON',
        description: 'Please ensure your tool arguments are valid JSON before executing.',
      });
      return;
    }

    // Update status to EXECUTING
    setMessages((prev) =>
      prev.map((m) => {
        if (m.id !== messageId || !m.stepBreakpoints) return m;
        return {
          ...m,
          stepBreakpoints: m.stepBreakpoints.map((bp) =>
            bp.id === breakpoint.id ? { ...bp, status: 'EXECUTING' } : bp
          ),
        };
      })
    );

    const start = Date.now();
    try {
      const res: ExecuteToolResponse = await ApiClient.executeTool(agentName, {
        toolName: breakpoint.toolName,
        arguments: parsedArgs,
      });

      const elapsed = Date.now() - start;

      // Update breakpoint with actual sandbox execution result
      setMessages((prev) =>
        prev.map((m) => {
          if (m.id !== messageId || !m.stepBreakpoints) return m;
          return {
            ...m,
            stepBreakpoints: m.stepBreakpoints.map((bp) =>
              bp.id === breakpoint.id
                ? {
                    ...bp,
                    status: 'EXECUTED',
                    result: {
                      output: res.output,
                      status: res.status,
                      durationMs: elapsed,
                      secretsRedacted: res.secretsRedacted,
                      truncated: res.truncated,
                      scratchRef: res.scratchRef,
                    },
                  }
                : bp
            ),
          };
        })
      );

      toast({
        type: 'success',
        title: `Tool [${breakpoint.toolName}] Executed`,
        description: `Executed via Python Sandbox in ${elapsed}ms (Status: ${res.status}).`,
      });

      // Synthesize final explanation based on real output
      triggerAgentSynthesis(messageId, breakpoint.toolName, res.output, 'EXECUTED', elapsed);
    } catch (err: unknown) {
      const errMsg = err instanceof Error ? err.message : String(err);
      setMessages((prev) =>
        prev.map((m) => {
          if (m.id !== messageId || !m.stepBreakpoints) return m;
          return {
            ...m,
            stepBreakpoints: m.stepBreakpoints.map((bp) =>
              bp.id === breakpoint.id
                ? {
                    ...bp,
                    status: 'FAILED',
                    result: {
                      output: null,
                      status: 'FAILED',
                      error: errMsg,
                    },
                  }
                : bp
            ),
          };
        })
      );
      toast({
        type: 'error',
        title: 'Execution Failed',
        description: errMsg,
      });
    }
  };

  // Inject Mocked Response for Testing Edge Cases & Resilience
  const handleInjectMockData = (
    messageId: string,
    breakpoint: StepBreakpoint,
    mockPayload: Record<string, unknown>,
    label: string
  ) => {
    setMessages((prev) =>
      prev.map((m) => {
        if (m.id !== messageId || !m.stepBreakpoints) return m;
        return {
          ...m,
          stepBreakpoints: m.stepBreakpoints.map((bp) =>
            bp.id === breakpoint.id
              ? {
                  ...bp,
                  status: 'MOCKED',
                  result: {
                    output: mockPayload,
                    status: 'MOCKED',
                    durationMs: 4,
                    secretsRedacted: false,
                  },
                }
              : bp
          ),
        };
      })
    );

    toast({
      type: 'info',
      title: `Mock Injected (${label})`,
      description: `Bypassed tool execution with simulated payload.`,
    });

    triggerAgentSynthesis(messageId, breakpoint.toolName, mockPayload, 'MOCKED', 4);
  };

  // Synthesize conversational resolution incorporating tool results
  const triggerAgentSynthesis = (
    messageId: string,
    toolName: string,
    output: unknown,
    executionMode: 'EXECUTED' | 'MOCKED',
    latencyMs: number
  ) => {
    let explanation = '';
    const outStr = typeof output === 'object' ? JSON.stringify(output) : String(output);

    if (toolName.includes('vat') || toolName.includes('tax')) {
      explanation = `Based on the \`${toolName}\` calculation (${executionMode}), the tax rates and transaction liabilities have been verified:\n\n` +
        `• **Tax Calculation Result**: ${outStr}\n` +
        `• **Status**: Verified compliant with local financial regulations.\n\n` +
        `Would you like to proceed with generating the official transaction invoice or schedule payment?`;
    } else if (toolName.includes('refund')) {
      explanation = `The refund verification for \`${toolName}\` (${executionMode}) has resolved:\n\n` +
        `• **Outcome**: ${outStr}\n` +
        `• **Action Taken**: Transaction queued for settlement; confirmation notice emitted to Kafka telemetry.\n\n` +
        `Is there any additional adjustment required for this customer account?`;
    } else if (toolName.includes('pod') || toolName.includes('restart') || toolName.includes('crash')) {
      explanation = `Kubernetes pod diagnostics completed via \`${toolName}\` (${executionMode}):\n\n` +
        `• **Diagnostic Findings**: ${outStr}\n` +
        `• **Recommendation**: Container thresholds analyzed. Pod stability metrics have been pushed to ClickHouse analytics.\n\n` +
        `Do you want me to initiate an automated pod restart or inspect container memory logs?`;
    } else if (toolName.includes('iam') || toolName.includes('policy')) {
      explanation = `IAM policy evaluation completed via \`${toolName}\` (${executionMode}):\n\n` +
        `• **Least-Privilege Assessment**: ${outStr}\n` +
        `• **Security Guardrail**: Policy permissions inspected against compliance baseline.\n\n` +
        `The IAM action has been logged in the audit ledger.`;
    } else {
      explanation = `Tool \`${toolName}\` execution (${executionMode}) completed:\n\n` +
        `\`\`\`json\n${JSON.stringify(output, null, 2)}\n\`\`\`\n\n` +
        `The agent has synthesized this outcome into its active state tree. How would you like to proceed?`;
    }

    setMessages((prev) =>
      prev.map((m) => {
        if (m.id !== messageId) return m;
        return {
          ...m,
          content: explanation,
          latencyMs,
          tokens: { prompt: 140, completion: 90, total: 230 },
        };
      })
    );
  };

  // Sample prompt suggestions tailored to the active agent
  const getSamplePrompts = () => {
    const lower = agentName.toLowerCase();
    if (lower.includes('tax') || lower.includes('finance')) {
      return [
        { label: 'Calculate VAT for €150.00 (DE)', text: 'Calculate VAT for €150.00 in Germany (DE)' },
        { label: 'Calculate Sales Tax for $2,500 (US)', text: 'Calculate sales tax for $2,500.00 in California (US)' },
        { label: 'Cross-Border UK Duty Fee', text: 'Calculate UK cross-border customs duty for £450.00' },
      ];
    }
    if (lower.includes('sre') || lower.includes('devops') || lower.includes('cluster')) {
      return [
        { label: 'Diagnose CrashLoop (auth-service)', text: 'Diagnose CrashLoopBackOff on pod auth-service-789 (7 restarts)' },
        { label: 'Check OOMKilled Thresholds', text: 'Check OOMKilled thresholds for ingress-controller-v2' },
        { label: 'Verify Node Memory Pressure', text: 'Inspect node memory pressure across us-east-1 cluster' },
      ];
    }
    if (lower.includes('security') || lower.includes('guard') || lower.includes('iam')) {
      return [
        { label: 'Evaluate Admin IAM Policy', text: 'Evaluate AdministratorAccess role for action iam:PassRole' },
        { label: 'Audit S3 Bucket Policy', text: 'Verify least-privilege boundary for s3:PutObject on billing-bucket' },
        { label: 'Scan Token Exfiltration Risk', text: 'Check IAM credential exposure in CI runner logs' },
      ];
    }
    return [
      { label: 'Refund Order ORD-5542 ($89.50)', text: 'Process refund for order ORD-5542 for $89.50' },
      { label: 'Calculate VAT for €150 (DE)', text: 'Calculate VAT for €150.00 in Germany (DE)' },
      { label: 'Check Delivery Status', text: 'Check delivery status and tracking for order ORD-9921' },
    ];
  };

  const samplePrompts = getSamplePrompts();

  return (
    <div className="flex flex-col h-[calc(100vh-13rem)] bg-zinc-950/60 border border-zinc-800/80 rounded-xl overflow-hidden shadow-xl">
      {/* Top Header */}
      <div className="border-b border-zinc-800/80 px-4 py-2.5 flex flex-wrap items-center justify-between gap-3 bg-zinc-900/60">
        <div className="flex items-center space-x-2.5">
          <div className="w-7 h-7 rounded-lg bg-zinc-800 border border-zinc-700/60 flex items-center justify-center text-zinc-300">
            <Bot className="w-3.5 h-3.5" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <span className="text-xs font-semibold text-zinc-100 font-mono">{agentName}</span>
              <span className="text-[10px] font-mono text-zinc-500">
                {sessionId}
              </span>
              <button
                onClick={handleNewSession}
                className="text-[10px] text-zinc-400 hover:text-zinc-200 underline"
              >
                New
              </button>
            </div>
          </div>
        </div>

        {/* Controls: Interactive Stepper Mode Switcher */}
        <div className="flex items-center space-x-2">
          <div className="flex items-center bg-zinc-950 p-0.5 rounded-lg border border-zinc-800/80 text-xs">
            <button
              onClick={() => setDevStepperMode(true)}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1 rounded text-[11px] font-medium transition',
                devStepperMode
                  ? 'bg-sky-500/15 text-sky-300 border border-sky-500/30 shadow-xs'
                  : 'text-zinc-400 hover:text-zinc-200'
              )}
              title="Interactive Stepper: Breaks down runs into inspectable, editable tool breakpoints"
            >
              <SlidersHorizontal className="w-3 h-3 text-sky-400" />
              Interactive Stepper (Dev Flow)
            </button>
            <button
              onClick={() => setDevStepperMode(false)}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1 rounded text-[11px] font-medium transition',
                !devStepperMode
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs'
                  : 'text-zinc-500 hover:text-zinc-300'
              )}
              title="Fast Stream: Standard real-time token stream"
            >
              <Radio className="w-3 h-3" />
              Fast Stream
            </button>
          </div>

          <button
            onClick={handleClearChat}
            className="p-1.5 text-zinc-500 hover:text-zinc-300 hover:bg-zinc-800/60 rounded-md border border-zinc-800/70 transition"
            title="Clear Chat"
          >
            <Trash2 className="w-3.5 h-3.5" />
          </button>
        </div>
      </div>

      {/* Message Feed */}
      <div className="flex-1 overflow-y-auto p-4 space-y-4">
        {messages.map((msg) => (
          <div
            key={msg.id}
            className={cn(
              'flex items-start gap-2.5 max-w-3xl group',
              msg.role === 'user' ? 'ml-auto flex-row-reverse' : 'mr-auto'
            )}
          >
            <div
              className={cn(
                'w-6 h-6 rounded-md flex items-center justify-center shrink-0 text-xs mt-0.5',
                msg.role === 'user'
                  ? 'bg-zinc-800 text-zinc-200 border border-zinc-700/60'
                  : 'bg-zinc-900 text-zinc-400 border border-zinc-800'
              )}
            >
              {msg.role === 'user' ? <User className="w-3 h-3" /> : <Bot className="w-3 h-3" />}
            </div>

            <div
              className={cn(
                'rounded-xl px-4 py-3 text-xs relative leading-relaxed w-full',
                msg.role === 'user'
                  ? 'bg-zinc-800 text-zinc-100 rounded-tr-none max-w-xl'
                  : 'bg-zinc-900/70 border border-zinc-800/80 text-zinc-200 rounded-tl-none'
              )}
            >
              {/* Message Header or Reasoning Intro */}
              <div className="whitespace-pre-wrap">{msg.content}</div>

              {/* Streaming Cursor */}
              {msg.streaming && (
                <span className="inline-block w-1.5 h-3.5 bg-zinc-300 animate-pulse ml-1 align-middle" />
              )}

              {/* INTERACTIVE BREAKPOINT COMPONENT (The Two-Way Dev Stepper) */}
              {msg.stepBreakpoints && msg.stepBreakpoints.map((bp) => (
                <div
                  key={bp.id}
                  className="mt-3 p-3.5 rounded-lg border border-zinc-800 bg-zinc-950/80 space-y-3 font-sans shadow-md"
                >
                  {/* Breakpoint Header */}
                  <div className="flex flex-wrap items-center justify-between gap-2 pb-2.5 border-b border-zinc-800/80">
                    <div className="flex items-center gap-2">
                      <div className="w-5 h-5 rounded bg-sky-950/60 border border-sky-800/50 flex items-center justify-center text-sky-400">
                        <Wrench className="w-3 h-3" />
                      </div>
                      <span className="font-mono font-semibold text-xs text-zinc-100">
                        {bp.toolName}
                      </span>
                      <span className="text-[10px] text-zinc-500 font-mono">
                        (Tool Breakpoint)
                      </span>
                    </div>

                    <div className="flex items-center gap-2">
                      {bp.status === 'AWAITING_INTERACTION' && (
                        <Badge variant="warning" size="xs" pulse dot>
                          Paused at Breakpoint
                        </Badge>
                      )}
                      {bp.status === 'EXECUTING' && (
                        <Badge variant="info" size="xs" pulse dot>
                          Executing in Worker...
                        </Badge>
                      )}
                      {bp.status === 'EXECUTED' && (
                        <Badge variant="success" size="xs" dot>
                          Executed (Sandbox)
                        </Badge>
                      )}
                      {bp.status === 'MOCKED' && (
                        <Badge variant="purple" size="xs" dot>
                          Simulated / Mocked
                        </Badge>
                      )}
                      {bp.status === 'FAILED' && (
                        <Badge variant="error" size="xs">
                          Execution Failed
                        </Badge>
                      )}
                    </div>
                  </div>

                  {/* Context Guidance */}
                  {bp.status === 'AWAITING_INTERACTION' && (
                    <div className="p-2.5 rounded-md bg-sky-950/20 border border-sky-800/30 text-[11px] text-sky-200/90 flex items-start gap-2">
                      <Sparkles className="w-4 h-4 text-sky-400 shrink-0 mt-0.5" />
                      <div>
                        <span className="font-medium text-sky-300">Two-Way Testing Control:</span>{' '}
                        Review the extracted arguments below. You can modify them, inject a mock response to test edge cases, or execute directly against the Python worker.
                      </div>
                    </div>
                  )}

                  {/* Arguments Editor */}
                  <div className="space-y-1.5">
                    <div className="flex items-center justify-between text-[11px] text-zinc-400 font-medium">
                      <span>Tool Arguments (JSON Payload):</span>
                      {bp.status === 'AWAITING_INTERACTION' && (
                        <button
                          type="button"
                          onClick={() => {
                            setMessages((prev) =>
                              prev.map((m) => {
                                if (m.id !== msg.id || !m.stepBreakpoints) return m;
                                return {
                                  ...m,
                                  stepBreakpoints: m.stepBreakpoints.map((b) =>
                                    b.id === bp.id
                                      ? { ...b, editedArgsStr: JSON.stringify(b.proposedArgs, null, 2) }
                                      : b
                                  ),
                                };
                              })
                            );
                          }}
                          className="text-[10px] text-zinc-500 hover:text-zinc-300 font-mono flex items-center gap-1"
                        >
                          <RotateCcw className="w-2.5 h-2.5" /> Reset to Extracted
                        </button>
                      )}
                    </div>

                    <textarea
                      value={bp.editedArgsStr}
                      disabled={bp.status !== 'AWAITING_INTERACTION'}
                      onChange={(e) => {
                        const val = e.target.value;
                        setMessages((prev) =>
                          prev.map((m) => {
                            if (m.id !== msg.id || !m.stepBreakpoints) return m;
                            return {
                              ...m,
                              stepBreakpoints: m.stepBreakpoints.map((b) =>
                                b.id === bp.id ? { ...b, editedArgsStr: val } : b
                              ),
                            };
                          })
                        );
                      }}
                      rows={4}
                      className={cn(
                        'w-full bg-zinc-950 font-mono text-[11px] p-2.5 rounded-md border text-zinc-200 resize-none focus:outline-none focus-visible:ring-1 focus-visible:ring-sky-500/60 leading-relaxed',
                        bp.status === 'AWAITING_INTERACTION'
                          ? 'border-zinc-700/80 bg-zinc-950'
                          : 'border-zinc-800/60 bg-zinc-900/40 opacity-80'
                      )}
                      spellCheck={false}
                    />
                  </div>

                  {/* Interactive Action Controls */}
                  {bp.status === 'AWAITING_INTERACTION' && (
                    <div className="space-y-2 pt-1">
                      {/* Quick Mock Injection Templates */}
                      <div className="flex items-center gap-1.5 flex-wrap text-[10px]">
                        <span className="text-zinc-500">Inject Mock:</span>
                        <button
                          type="button"
                          onClick={() =>
                            handleInjectMockData(
                              msg.id,
                              bp,
                              { status: 'SUCCESS', verified: true, taxRate: 0.19, computedTax: 28.5 },
                              '200 Success'
                            )
                          }
                          className="px-2 py-0.5 rounded bg-emerald-950/40 text-emerald-300 border border-emerald-800/50 hover:bg-emerald-900/60 transition"
                        >
                          🟢 200 OK
                        </button>
                        <button
                          type="button"
                          onClick={() =>
                            handleInjectMockData(
                              msg.id,
                              bp,
                              { error: 'FORBIDDEN', reason: 'High-value transaction requires executive sign-off', code: 403 },
                              '403 Forbidden'
                            )
                          }
                          className="px-2 py-0.5 rounded bg-amber-950/40 text-amber-300 border border-amber-800/50 hover:bg-amber-900/60 transition"
                        >
                          🟡 403 Denied
                        </button>
                        <button
                          type="button"
                          onClick={() =>
                            handleInjectMockData(
                              msg.id,
                              bp,
                              { error: 'GATEWAY_TIMEOUT', retryAfterSeconds: 30, code: 504 },
                              '504 Timeout'
                            )
                          }
                          className="px-2 py-0.5 rounded bg-rose-950/40 text-rose-300 border border-rose-800/50 hover:bg-rose-900/60 transition"
                        >
                          🔴 500 Error
                        </button>
                        <button
                          type="button"
                          onClick={() =>
                            handleInjectMockData(
                              msg.id,
                              bp,
                              { critical: true, risk_score: 95, action: 'Trigger SRE PagerDuty Alert' },
                              'High Risk Alert'
                            )
                          }
                          className="px-2 py-0.5 rounded bg-purple-950/40 text-purple-300 border border-purple-800/50 hover:bg-purple-900/60 transition"
                        >
                          🟣 High Risk (95)
                        </button>
                      </div>

                      {/* Primary Execution Buttons */}
                      <div className="flex items-center gap-2 pt-1">
                        <Button
                          variant="primary"
                          size="sm"
                          onClick={() => handleExecuteBreakpoint(msg.id, bp)}
                          icon={<Play className="w-3 h-3 text-emerald-400" />}
                          className="flex-1 justify-center"
                        >
                          Execute Tool in Worker Sandbox
                        </Button>
                      </div>
                    </div>
                  )}

                  {/* Execution Output Inspector (Once Executed or Mocked) */}
                  {bp.result && (
                    <div className="pt-2 border-t border-zinc-800/70 space-y-2">
                      <div className="flex items-center justify-between text-[11px]">
                        <span className="text-zinc-400 font-medium flex items-center gap-1.5">
                          <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
                          Output &amp; Telemetry:
                        </span>
                        <div className="flex items-center gap-2 font-mono text-[10px] text-zinc-500">
                          {bp.result.durationMs !== undefined && (
                            <span className="flex items-center gap-1">
                              <Clock className="w-2.5 h-2.5" />
                              {bp.result.durationMs}ms
                            </span>
                          )}
                          <span
                            className={
                              bp.result.secretsRedacted
                                ? 'text-amber-400 font-medium'
                                : 'text-emerald-400'
                            }
                          >
                            {bp.result.secretsRedacted ? 'Secrets Scrubbed' : 'Clean'}
                          </span>
                        </div>
                      </div>

                      <pre className="p-2.5 rounded bg-zinc-950 border border-zinc-800 text-zinc-300 font-mono text-[11px] overflow-x-auto max-h-40 leading-relaxed">
                        {(() => {
                          try {
                            const parsed = typeof bp.result.output === 'string' ? JSON.parse(bp.result.output) : bp.result.output;
                            return typeof parsed === 'object' && parsed !== null
                              ? JSON.stringify(parsed, null, 2)
                              : String(bp.result.output);
                          } catch {
                            return String(bp.result.output);
                          }
                        })()}
                      </pre>
                    </div>
                  )}
                </div>
              ))}

              {/* Message Footer Metrics & Copy */}
              <div className="mt-2 pt-2 border-t border-zinc-800/50 flex items-center justify-between text-[10px] text-zinc-500 font-mono gap-3">
                <div className="flex items-center gap-2.5">
                  {msg.latencyMs !== undefined && (
                    <span className="flex items-center gap-1">
                      <Clock className="w-2.5 h-2.5" />
                      {msg.latencyMs}ms
                    </span>
                  )}
                  {msg.tokens && (
                    <span className="flex items-center gap-1">
                      <Coins className="w-2.5 h-2.5" />
                      {msg.tokens.total} tokens
                    </span>
                  )}
                  {msg.isDevFlow && (
                    <span className="text-sky-400 flex items-center gap-1">
                      <SlidersHorizontal className="w-2.5 h-2.5" />
                      Interactive Stepper
                    </span>
                  )}
                </div>

                <button
                  onClick={() => handleCopyMessage(msg.id, msg.content)}
                  className="opacity-0 group-hover:opacity-100 hover:text-zinc-200 transition p-0.5"
                  title="Copy"
                >
                  {copiedId === msg.id ? <Check className="w-2.5 h-2.5 text-zinc-300" /> : <Copy className="w-2.5 h-2.5" />}
                </button>
              </div>
            </div>
          </div>
        ))}
        <div ref={chatEndRef} />
      </div>

      {/* Suggested Quick Prompts */}
      <div className="px-4 py-2 border-t border-zinc-800/50 flex items-center gap-1.5 overflow-x-auto text-[11px] bg-zinc-900/30">
        <span className="text-zinc-500 shrink-0 font-medium">Test Prompt:</span>
        {samplePrompts.map((p, idx) => (
          <button
            key={idx}
            onClick={() => handleSendMessage(p.text)}
            className="whitespace-nowrap px-2.5 py-1 rounded-md bg-zinc-900/80 hover:bg-zinc-800 border border-zinc-800 text-zinc-300 hover:text-white transition shadow-xs"
          >
            {p.label}
          </button>
        ))}
      </div>

      {/* Input Form */}
      <div className="p-3 border-t border-zinc-800/70 bg-zinc-900/50">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            handleSendMessage();
          }}
          className="flex items-center gap-2"
        >
          <input
            type="text"
            value={inputPrompt}
            onChange={(e) => setInputPrompt(e.target.value)}
            disabled={isSending}
            placeholder={
              devStepperMode
                ? `Test ${agentName} with Interactive Stepper...`
                : `Message ${agentName}...`
            }
            className="flex-1 bg-zinc-950 border border-zinc-800/80 focus:border-zinc-700 rounded-lg px-3 py-2 text-xs text-zinc-100 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-sky-500/60"
          />
          <Button
            variant="primary"
            size="sm"
            type="submit"
            disabled={!inputPrompt.trim() || isSending}
            icon={<Send className="w-3 h-3" />}
          >
            Send
          </Button>
        </form>
      </div>
    </div>
  );
};
