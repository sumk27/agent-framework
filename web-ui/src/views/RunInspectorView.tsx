import React, { useState } from 'react';
import {
  Clock,
  Coins,
  ShieldCheck,
  RefreshCw,
  Check,
  X,
  Radio,
  ArrowRight,
  GitFork,
  CheckCircle2,
} from 'lucide-react';
import { useAgentRun } from '../hooks/useAgentRun';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { EmptyState } from '../components/ui/EmptyState';
import { cn } from '../lib/utils';

interface RunInspectorViewProps {
  agentName: string;
}

export const RunInspectorView: React.FC<RunInspectorViewProps> = ({ agentName }) => {
  const [promptInput, setPromptInput] = useState('Process customer refund for order ORD-1092 ($150.00)');
  const [selectedEnvironment, setSelectedEnvironment] = useState<'dev' | 'prod'>('prod');
  const [approvalComments, setApprovalComments] = useState('');
  const [selectedStepIdx, setSelectedStepIdx] = useState<number | null>(null);
  const [editableArgs, setEditableArgs] = useState('');
  const [activeInspectorTab, setActiveInspectorTab] = useState<'timeline' | 'statetree'>('timeline');

  const {
    activeRunId,
    setActiveRunId,
    runDetails,
    loadingDetails,
    creatingRun,
    recentRunIds,
    approvalSubmitting,
    createRun,
    submitApproval,
  } = useAgentRun(agentName);

  // Sync proposed tool arguments when waiting for human approval
  React.useEffect(() => {
    if (runDetails?.pendingApproval?.toolArguments) {
      setEditableArgs(JSON.stringify(runDetails.pendingApproval.toolArguments, null, 2));
    } else if (runDetails?.status === 'WAITING_APPROVAL' && !editableArgs) {
      setEditableArgs('{\n  "orderId": "ORD-1092",\n  "amount": 150.0\n}');
    }
  }, [runDetails?.pendingApproval, runDetails?.status, editableArgs]);

  const handleCreateRun = async (customPrompt?: string) => {
    const text = customPrompt || promptInput;
    if (!text.trim()) return;
    await createRun(text, selectedEnvironment);
  };

  const handleApprovalAction = async (approved: boolean) => {
    if (!activeRunId) return;
    let modifiedArgs: Record<string, any> | undefined = undefined;
    if (approved && editableArgs.trim()) {
      try {
        modifiedArgs = JSON.parse(editableArgs);
      } catch (err) {
        console.warn('Failed to parse modified arguments JSON', err);
      }
    }
    await submitApproval(
      activeRunId,
      approved,
      approvalComments || (approved ? 'Approved by operator after parameter verification' : 'Rejected by operator'),
      modifiedArgs
    );
    setApprovalComments('');
  };

  const getStatusBadge = (status: string) => {
    switch (status) {
      case 'COMPLETED':
        return (
          <span className="flex items-center gap-1.5 text-xs text-emerald-400 font-medium">
            <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
            <span>Completed</span>
          </span>
        );
      case 'WAITING_APPROVAL':
        return (
          <span className="flex items-center gap-1.5 text-xs text-amber-400 font-medium">
            <span className="w-1.5 h-1.5 rounded-full bg-amber-400 animate-ping" />
            <span>Waiting Approval</span>
          </span>
        );
      case 'RUNNING':
        return (
          <span className="flex items-center gap-1.5 text-xs text-sky-400 font-medium">
            <RefreshCw className="w-3 h-3 animate-spin" />
            <span>Running</span>
          </span>
        );
      case 'FAILED':
      case 'REJECTED':
        return (
          <span className="flex items-center gap-1.5 text-xs text-rose-400 font-medium">
            <span className="w-1.5 h-1.5 rounded-full bg-rose-400" />
            <span>{status}</span>
          </span>
        );
      default:
        return <span className="text-xs text-zinc-400">{status}</span>;
    }
  };

  return (
    <div className="space-y-4">
      {/* Run Trigger Card */}
      <Card className="p-4 space-y-3">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <span className="text-xs font-medium text-zinc-200">Execute Asynchronous Workflow</span>
          <div className="flex items-center gap-1 bg-zinc-950 p-0.5 rounded-lg border border-zinc-800/70 text-xs">
            <button
              onClick={() => setSelectedEnvironment('dev')}
              className={cn(
                'px-2.5 py-1 rounded text-[11px] font-medium transition',
                selectedEnvironment === 'dev' ? 'bg-zinc-800 text-zinc-100' : 'text-zinc-500 hover:text-zinc-300'
              )}
            >
              Dev
            </button>
            <button
              onClick={() => setSelectedEnvironment('prod')}
              className={cn(
                'px-2.5 py-1 rounded text-[11px] font-medium transition',
                selectedEnvironment === 'prod' ? 'bg-zinc-800 text-zinc-100' : 'text-zinc-500 hover:text-zinc-300'
              )}
            >
              Prod
            </button>
          </div>
        </div>

        <div className="flex flex-col sm:flex-row gap-2">
          <input
            type="text"
            value={promptInput}
            onChange={(e) => setPromptInput(e.target.value)}
            placeholder="Enter workflow prompt (e.g. 'Process refund for order ORD-1092')"
            className="flex-1 bg-zinc-950 border border-zinc-800/80 rounded-lg px-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-zinc-400"
          />
          <Button
            variant="primary"
            size="sm"
            disabled={creatingRun || !promptInput.trim()}
            loading={creatingRun}
            onClick={() => handleCreateRun()}
          >
            {creatingRun ? 'Starting...' : 'Start Execution'}
          </Button>
        </div>

        {/* Quick Scenarios */}
        <div className="flex items-center gap-2 overflow-x-auto text-[11px] pt-0.5">
          <span className="text-zinc-500 shrink-0">Scenarios:</span>
          <button
            onClick={() => {
              setPromptInput('Calculate VAT for invoice EUR-9041');
              handleCreateRun('Calculate VAT for invoice EUR-9041');
            }}
            className="px-2 py-0.5 bg-zinc-900/60 hover:bg-zinc-850 border border-zinc-800/70 rounded text-[11px] text-zinc-400 hover:text-zinc-200 transition whitespace-nowrap"
          >
            Auto Run (VAT Calculation)
          </button>
          <button
            onClick={() => {
              setPromptInput('Process refund for order ORD-1092 ($150.00)');
              handleCreateRun('Process refund for order ORD-1092 ($150.00)');
            }}
            className="px-2 py-0.5 bg-zinc-900/60 hover:bg-zinc-850 border border-amber-900/40 rounded text-[11px] text-amber-400/90 hover:text-amber-300 transition whitespace-nowrap"
          >
            Sensitive Refund (Triggers HITL Gate)
          </button>
        </div>
      </Card>

      {/* Main Grid: Recent Runs vs Run Details */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
        {/* Left: Recent Runs Selector (4 cols) */}
        <div className="lg:col-span-4 border border-zinc-800/70 rounded-xl overflow-hidden flex flex-col bg-zinc-900/20">
          <div className="border-b border-zinc-800/70 px-3.5 py-2.5 flex items-center justify-between bg-zinc-900/40">
            <span className="text-xs font-medium text-zinc-300">Recent Runs</span>
            <span className="text-[11px] font-mono text-zinc-500">{recentRunIds.length}</span>
          </div>

          <div className="p-2 divide-y divide-zinc-800/40 flex-1 overflow-y-auto max-h-[500px]">
            {recentRunIds.length === 0 ? (
              <EmptyState
                title="No runs recorded"
                description="Start an execution run above to inspect live traces."
              />
            ) : (
              recentRunIds.map((id) => (
                <button
                  key={id}
                  onClick={() => {
                    setActiveRunId(id);
                    setSelectedStepIdx(null);
                  }}
                  className={cn(
                    'w-full text-left p-2.5 rounded-lg transition flex items-center justify-between my-0.5',
                    activeRunId === id ? 'bg-zinc-800/80 text-white' : 'hover:bg-zinc-900/60 text-zinc-400'
                  )}
                >
                  <div className="truncate pr-2">
                    <p className="font-mono text-xs truncate">{id}</p>
                    <p className="text-[10px] text-zinc-500 truncate mt-0.5">{agentName}</p>
                  </div>
                  {activeRunId === id && <Radio className="w-3 h-3 text-zinc-300 shrink-0" />}
                </button>
              ))
            )}
          </div>
        </div>

        {/* Right: Detailed Run Inspection & Visual DAG Pipeline (8 cols) */}
        <Card className="lg:col-span-8 p-4">
          {!runDetails ? (
            <EmptyState
              icon={<Clock className="w-5 h-5 text-zinc-600" />}
              title="No run selected"
              description="Select a run from the list to view real-time DAG checkpoints."
            />
          ) : (
            <div className="space-y-4">
              {/* Run Header & Telemetry */}
              <div className="flex flex-wrap items-center justify-between gap-3 pb-3 border-b border-zinc-800/70">
                <div>
                  <div className="flex items-center gap-2.5">
                    <h3 className="text-sm font-semibold text-zinc-100 font-mono">{runDetails.runId}</h3>
                    {getStatusBadge(runDetails.status)}
                    {loadingDetails && <RefreshCw className="w-3 h-3 animate-spin text-zinc-400" />}
                  </div>
                  <p className="text-[11px] text-zinc-500 mt-0.5 font-mono">
                    Engine: {runDetails.engine} &bull; Env: {runDetails.environment} &bull; v{runDetails.agentVersion}
                  </p>
                </div>

                <div className="flex items-center gap-3 bg-zinc-950 px-3 py-1.5 rounded-lg border border-zinc-800/70 text-xs font-mono text-zinc-400">
                  <div className="flex items-center gap-1 text-zinc-300">
                    <Clock className="w-3 h-3 text-zinc-500" />
                    <span>{runDetails.durationMs}ms</span>
                  </div>
                  <div className="flex items-center gap-1 text-zinc-300">
                    <Coins className="w-3 h-3 text-zinc-500" />
                    <span>{runDetails.totalTokens} tokens</span>
                  </div>
                  <div className="text-zinc-200 font-semibold">
                    ${runDetails.costUsd.toFixed(4)}
                  </div>
                </div>
              </div>

              {/* Retool-Style Horizontal DAG Workflow Pipeline */}
              <div className="bg-zinc-950/70 p-3 rounded-xl border border-zinc-800/80 space-y-2">
                <div className="flex items-center justify-between text-[11px] text-zinc-400 font-medium">
                  <span className="flex items-center gap-1.5">
                    <GitFork className="w-3.5 h-3.5 text-sky-400" />
                    Execution Graph Topology (DAG)
                  </span>
                  <span className="text-zinc-500 font-mono">{runDetails.checkpoints.length} nodes</span>
                </div>

                <div className="flex items-center gap-1 overflow-x-auto py-1 scrollbar-none">
                  {runDetails.checkpoints.map((cp, idx) => {
                    const isSelected = selectedStepIdx === idx;
                    const isWaiting = runDetails.status === 'WAITING_APPROVAL' && idx === runDetails.checkpoints.length - 1;
                    return (
                      <React.Fragment key={idx}>
                        <button
                          type="button"
                          onClick={() => setSelectedStepIdx(isSelected ? null : idx)}
                          className={cn(
                            'flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg border text-xs font-mono transition shrink-0',
                            isSelected
                              ? 'bg-zinc-800 border-zinc-600 text-white shadow-xs'
                              : isWaiting
                              ? 'bg-amber-950/30 border-amber-800/80 text-amber-300'
                              : 'bg-zinc-900/60 border-zinc-800/80 text-zinc-400 hover:text-zinc-200 hover:border-zinc-700'
                          )}
                        >
                          <span className="w-4 h-4 rounded bg-zinc-800 flex items-center justify-center text-[10px] text-zinc-300">
                            {cp.stepNumber}
                          </span>
                          <span className="truncate max-w-[120px] font-sans font-medium">{cp.stepName}</span>
                          {isWaiting ? (
                            <span className="w-1.5 h-1.5 rounded-full bg-amber-400 animate-ping" />
                          ) : (
                            <CheckCircle2 className="w-3 h-3 text-emerald-400" />
                          )}
                        </button>
                        {idx < runDetails.checkpoints.length - 1 && (
                          <ArrowRight className="w-3 h-3 text-zinc-700 shrink-0" />
                        )}
                      </React.Fragment>
                    );
                  })}
                </div>
              </div>

              {/* Prompt & Output */}
              <div className="space-y-2.5">
                <div>
                  <span className="text-[11px] font-medium text-zinc-400 block mb-1">Input Prompt</span>
                  <div className="bg-zinc-950 p-2.5 rounded-lg border border-zinc-800/70 text-xs text-zinc-300">
                    {runDetails.inputPrompt}
                  </div>
                </div>

                {runDetails.outputResponse && (
                  <div>
                    <span className="text-[11px] font-medium text-zinc-400 block mb-1">Execution Output</span>
                    <div className="bg-zinc-950 p-2.5 rounded-lg border border-zinc-800/70 text-xs text-zinc-200">
                      {runDetails.outputResponse}
                    </div>
                  </div>
                )}
              </div>

              {/* Human-in-the-Loop Action Card */}
              {runDetails.status === 'WAITING_APPROVAL' && (
                <div className="bg-amber-950/20 border border-amber-800/40 p-4 rounded-xl space-y-3">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2 text-amber-300 text-xs font-semibold">
                      <ShieldCheck className="w-4 h-4" />
                      Human-in-the-Loop Approval Required
                    </div>
                    <span className="text-[10px] font-mono bg-amber-950/80 text-amber-300 border border-amber-800/60 px-2 py-0.5 rounded-md">
                      Action: {runDetails.pendingApproval?.toolName || 'process_refund'}
                    </span>
                  </div>

                  <p className="text-xs text-amber-200/80 leading-relaxed">
                    This step requested a sensitive action (<code className="font-mono text-amber-300 font-semibold">{runDetails.pendingApproval?.toolName || 'process_refund'}</code>). You can inspect and modify parameter values below before approving.
                  </p>

                  {/* Retool-style Interactive Parameter Editing Form */}
                  <div className="space-y-1.5">
                    <div className="flex items-center justify-between text-[11px] text-zinc-400">
                      <span className="font-medium text-amber-300/90">Proposed Tool Arguments (Editable):</span>
                      <button
                        type="button"
                        onClick={() => {
                          try {
                            setEditableArgs(JSON.stringify(JSON.parse(editableArgs), null, 2));
                          } catch (_) {}
                        }}
                        className="text-[10px] text-zinc-500 hover:text-zinc-300 hover:underline"
                      >
                        Format JSON
                      </button>
                    </div>
                    <textarea
                      rows={4}
                      value={editableArgs}
                      onChange={(e) => setEditableArgs(e.target.value)}
                      placeholder='{\n  "orderId": "ORD-1092",\n  "amount": 150.0\n}'
                      className="w-full font-mono text-xs bg-zinc-950 border border-amber-800/50 rounded-lg p-2.5 text-amber-200 placeholder-zinc-600 focus-visible:ring-1 focus-visible:ring-amber-400 focus:outline-none"
                    />
                  </div>

                  <div className="space-y-2">
                    <input
                      type="text"
                      value={approvalComments}
                      onChange={(e) => setApprovalComments(e.target.value)}
                      placeholder="Operator review comment..."
                      className="w-full bg-zinc-950 border border-amber-800/50 rounded-lg px-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-amber-400"
                    />

                    <div className="flex items-center gap-2 text-[11px] text-zinc-400">
                      <span className="text-zinc-500">Quick:</span>
                      <button
                        type="button"
                        onClick={() => setApprovalComments('Verified against original invoice & customer email')}
                        className="text-amber-400/90 hover:underline"
                      >
                        Verified invoice
                      </button>
                      <span>&bull;</span>
                      <button
                        type="button"
                        onClick={() => setApprovalComments('Adjusted parameter amount within authorized threshold')}
                        className="text-amber-400/90 hover:underline"
                      >
                        Adjusted within threshold
                      </button>
                    </div>
                  </div>

                  <div className="flex items-center gap-2 pt-1">
                    <Button
                      variant="primary"
                      size="sm"
                      loading={approvalSubmitting}
                      icon={<Check className="w-3.5 h-3.5" />}
                      onClick={() => handleApprovalAction(true)}
                    >
                      Approve &amp; Resume
                    </Button>
                    <Button
                      variant="danger"
                      size="sm"
                      disabled={approvalSubmitting}
                      icon={<X className="w-3.5 h-3.5" />}
                      onClick={() => handleApprovalAction(false)}
                    >
                      Reject
                    </Button>
                  </div>
                </div>
              )}

              {/* Retool-inspired Inspector Tabs: Trace Checkpoints vs State Tree */}
              <div className="space-y-3">
                <div className="flex items-center justify-between border-b border-zinc-800/70 pb-2">
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => setActiveInspectorTab('timeline')}
                      className={cn(
                        'px-2.5 py-1 text-xs font-medium rounded-md transition',
                        activeInspectorTab === 'timeline'
                          ? 'bg-zinc-800 text-zinc-100'
                          : 'text-zinc-400 hover:text-zinc-200'
                      )}
                    >
                      Checkpoints &amp; Trace Events
                    </button>
                    <button
                      type="button"
                      onClick={() => setActiveInspectorTab('statetree')}
                      className={cn(
                        'px-2.5 py-1 text-xs font-medium rounded-md transition',
                        activeInspectorTab === 'statetree'
                          ? 'bg-zinc-800 text-zinc-100'
                          : 'text-zinc-400 hover:text-zinc-200'
                      )}
                    >
                      Structured State Tree ({'{{ steps.X.output }}'})
                    </button>
                  </div>
                  <span className="text-[11px] font-mono text-zinc-500">
                    {runDetails.checkpoints.length} events
                  </span>
                </div>

                {activeInspectorTab === 'timeline' ? (
                  <div className="space-y-2">
                    {runDetails.checkpoints.map((cp, idx) => {
                      const isSelected = selectedStepIdx === idx;
                      return (
                        <div
                          key={idx}
                          className={cn(
                            'flex items-start gap-3 p-2.5 rounded-lg border text-xs font-mono transition',
                            isSelected
                              ? 'bg-zinc-900 border-zinc-600'
                              : 'bg-zinc-950 border-zinc-800/70'
                          )}
                        >
                          <div className="h-5 w-5 rounded bg-zinc-900 border border-zinc-800 flex items-center justify-center text-zinc-300 shrink-0 text-[10px]">
                            {cp.stepNumber}
                          </div>
                          <div className="flex-1 min-w-0">
                            <div className="flex items-center justify-between">
                              <span className="font-semibold text-zinc-200 flex items-center gap-1.5">
                                {cp.stepName}
                                <ArrowRight className="w-3 h-3 text-zinc-600" />
                              </span>
                              <span className="text-[10px] text-zinc-500">
                                {new Date(cp.timestamp).toLocaleTimeString()}
                              </span>
                            </div>
                            <p className="text-[11px] text-zinc-400 mt-0.5 truncate">{cp.statePayload}</p>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                ) : (
                  <div className="bg-zinc-950 p-3 rounded-lg border border-zinc-800/80 font-mono text-xs text-emerald-400 overflow-x-auto max-h-[300px]">
                    <pre className="whitespace-pre-wrap">
                      {JSON.stringify(
                        runDetails.stateTree || {
                          context: {
                            runId: runDetails.runId,
                            agentName: runDetails.agentName,
                            environment: runDetails.environment,
                            version: runDetails.agentVersion,
                          },
                          steps: runDetails.checkpoints.reduce((acc: Record<string, any>, cp) => {
                            acc[cp.stepName] = {
                              status: 'COMPLETED',
                              raw: cp.statePayload,
                            };
                            return acc;
                          }, {}),
                        },
                        null,
                        2
                      )}
                    </pre>
                  </div>
                )}
              </div>
            </div>
          )}
        </Card>
      </div>
    </div>
  );
};
