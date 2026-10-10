import React, { useState, useEffect } from 'react';
import {
  PlayCircle,
  Clock,
  Coins,
  CheckCircle2,
  XCircle,
  AlertCircle,
  ShieldCheck,
  Send,
  RefreshCw,
  Check,
  X,
  Radio,
  ArrowRight,
  Sparkles,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { RunDetailResponse } from '../api/types';
import { useToast } from '../components/Toast';

interface RunInspectorViewProps {
  agentName: string;
}

export const RunInspectorView: React.FC<RunInspectorViewProps> = ({ agentName }) => {
  const { toast } = useToast();
  const [promptInput, setPromptInput] = useState('Process customer refund for order ORD-1092 ($150.00)');
  const [selectedEnvironment, setSelectedEnvironment] = useState<'dev' | 'prod'>('prod');
  const [creatingRun, setCreatingRun] = useState(false);
  const [activeRunId, setActiveRunId] = useState<string | null>(null);
  const [runDetails, setRunDetails] = useState<RunDetailResponse | null>(null);
  const [loadingDetails, setLoadingDetails] = useState(false);
  const [recentRunIds, setRecentRunIds] = useState<string[]>([]);

  // Approval state
  const [approvalComments, setApprovalComments] = useState('');
  const [approvalSubmitting, setApprovalSubmitting] = useState(false);

  const handleCreateRun = async (customPrompt?: string) => {
    const text = customPrompt || promptInput;
    if (!text.trim()) return;
    setCreatingRun(true);
    try {
      const res = await ApiClient.createAsyncRun(agentName, {
        prompt: text,
        environment: selectedEnvironment,
      });
      setActiveRunId(res.runId);
      setRecentRunIds((prev) => [res.runId, ...prev.filter((id) => id !== res.runId)]);
      toast({
        type: 'info',
        title: 'Run Submitted to Temporal',
        description: `Run ID: ${res.runId} started in [${selectedEnvironment}].`,
      });
      await loadRun(res.runId);
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Failed to Start Run',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setCreatingRun(false);
    }
  };

  const loadRun = async (id: string) => {
    setLoadingDetails(true);
    try {
      const details = await ApiClient.getRunDetails(id);
      setRunDetails(details);
    } catch (err) {
      console.error('Failed to load run details', err);
    } finally {
      setLoadingDetails(false);
    }
  };

  useEffect(() => {
    if (!activeRunId) return;

    loadRun(activeRunId);

    const unsubscribe = ApiClient.streamRunEvents(activeRunId, {
      onStatus: () => loadRun(activeRunId),
      onCheckpoint: () => loadRun(activeRunId),
      onDone: () => loadRun(activeRunId),
    });

    const interval = setInterval(() => {
      if (runDetails?.status === 'RUNNING' || runDetails?.status === 'WAITING_APPROVAL') {
        loadRun(activeRunId);
      }
    }, 2000);

    return () => {
      unsubscribe();
      clearInterval(interval);
    };
  }, [activeRunId]);

  const handleApprovalAction = async (approved: boolean) => {
    if (!activeRunId) return;
    setApprovalSubmitting(true);
    try {
      await ApiClient.submitApproval(activeRunId, {
        approved,
        comments: approvalComments || (approved ? 'Approved by operator after invoice check' : 'Rejected by operator'),
      });
      toast({
        type: approved ? 'success' : 'error',
        title: approved ? 'Action Approved' : 'Action Rejected',
        description: `Run ${activeRunId} updated by operator.`,
      });
      setApprovalComments('');
      await loadRun(activeRunId);
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Approval Submission Failed',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setApprovalSubmitting(false);
    }
  };

  const getStatusBadge = (status: string) => {
    switch (status) {
      case 'COMPLETED':
        return (
          <span className="flex items-center gap-1 text-xs px-2.5 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 font-medium">
            <CheckCircle2 className="w-3.5 h-3.5" /> Completed
          </span>
        );
      case 'WAITING_APPROVAL':
        return (
          <span className="flex items-center gap-1 text-xs px-2.5 py-0.5 rounded-full bg-amber-500/10 text-amber-400 border border-amber-500/20 font-medium animate-pulse">
            <AlertCircle className="w-3.5 h-3.5" /> Waiting Approval
          </span>
        );
      case 'RUNNING':
        return (
          <span className="flex items-center gap-1 text-xs px-2.5 py-0.5 rounded-full bg-blue-500/10 text-blue-400 border border-blue-500/20 font-medium">
            <RefreshCw className="w-3.5 h-3.5 animate-spin" /> Running
          </span>
        );
      case 'REJECTED':
      case 'FAILED':
        return (
          <span className="flex items-center gap-1 text-xs px-2.5 py-0.5 rounded-full bg-red-500/10 text-red-400 border border-red-500/20 font-medium">
            <XCircle className="w-3.5 h-3.5" /> {status}
          </span>
        );
      default:
        return (
          <span className="text-xs px-2.5 py-0.5 rounded-full bg-slate-800 text-slate-300">
            {status}
          </span>
        );
    }
  };

  return (
    <div className="space-y-6">
      {/* Run Trigger Card */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-2xl space-y-4 shadow-sm">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <PlayCircle className="w-5 h-5 text-emerald-400" />
            <h3 className="text-base font-bold text-white">Execute Asynchronous Agent Workflow</h3>
          </div>
          <div className="flex items-center gap-2 bg-slate-950 p-1 rounded-xl border border-slate-800 text-xs">
            <button
              onClick={() => setSelectedEnvironment('dev')}
              className={`px-3 py-1 rounded-lg font-medium transition ${
                selectedEnvironment === 'dev' ? 'bg-slate-700 text-white' : 'text-slate-400'
              }`}
            >
              Dev
            </button>
            <button
              onClick={() => setSelectedEnvironment('prod')}
              className={`px-3 py-1 rounded-lg font-medium transition ${
                selectedEnvironment === 'prod' ? 'bg-emerald-600 text-white' : 'text-slate-400'
              }`}
            >
              Prod (Pinned)
            </button>
          </div>
        </div>

        <div className="flex flex-col md:flex-row gap-3">
          <input
            type="text"
            value={promptInput}
            onChange={(e) => setPromptInput(e.target.value)}
            placeholder="Enter workflow prompt (e.g. 'Process refund for order ORD-1092')"
            className="flex-1 bg-slate-950 border border-slate-800 focus:border-emerald-500/50 rounded-xl px-4 py-2.5 text-sm text-white placeholder-slate-500 focus:outline-none"
          />
          <button
            onClick={() => handleCreateRun()}
            disabled={creatingRun || !promptInput.trim()}
            className="px-6 py-2.5 bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white font-semibold rounded-xl text-xs transition flex items-center justify-center gap-2 shadow-md shadow-emerald-950/30 shrink-0"
          >
            <Send className="w-3.5 h-3.5" />
            {creatingRun ? 'Submitting to Temporal...' : 'Start Execution Run'}
          </button>
        </div>

        {/* Demo Scenario Presets */}
        <div className="flex items-center gap-2 pt-1 overflow-x-auto text-xs">
          <span className="text-slate-500 text-[11px] font-medium shrink-0 flex items-center gap-1">
            <Sparkles className="w-3 h-3 text-emerald-400" /> Quick Scenarios:
          </span>
          <button
            onClick={() => {
              setPromptInput('Calculate VAT for invoice EUR-9041');
              handleCreateRun('Calculate VAT for invoice EUR-9041');
            }}
            className="px-3 py-1 bg-slate-950 hover:bg-slate-800 border border-slate-800 rounded-full text-[11px] text-slate-300 transition whitespace-nowrap"
          >
            Scenario 1: Standard Auto Run (VAT)
          </button>
          <button
            onClick={() => {
              setPromptInput('Process refund for order ORD-1092 ($150.00)');
              handleCreateRun('Process refund for order ORD-1092 ($150.00)');
            }}
            className="px-3 py-1 bg-slate-950 hover:bg-slate-800 border border-amber-800/60 rounded-full text-[11px] text-amber-300 transition whitespace-nowrap"
          >
            Scenario 2: Sensitive Refund (Triggers HITL Approval)
          </button>
        </div>
      </div>

      {/* Main Grid: Recent Runs vs Run Details */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* Left: Recent Runs Selector (4 cols) */}
        <div className="lg:col-span-4 bg-slate-900 border border-slate-800 rounded-2xl overflow-hidden flex flex-col shadow-sm">
          <div className="bg-slate-950/80 border-b border-slate-800 px-4 py-3 flex items-center justify-between">
            <span className="text-xs font-bold text-white uppercase tracking-wider">Active & Recent Runs</span>
            <span className="text-[11px] font-mono text-slate-400">{recentRunIds.length} runs</span>
          </div>

          <div className="p-3 divide-y divide-slate-800/60 flex-1 overflow-y-auto max-h-[500px]">
            {recentRunIds.length === 0 ? (
              <div className="text-center py-12 text-xs text-slate-500">
                No runs recorded yet. Start an execution run above.
              </div>
            ) : (
              recentRunIds.map((id) => (
                <button
                  key={id}
                  onClick={() => setActiveRunId(id)}
                  className={`w-full text-left p-3 rounded-xl transition flex items-center justify-between my-1 ${
                    activeRunId === id ? 'bg-slate-800/90 text-white' : 'hover:bg-slate-950/60 text-slate-300'
                  }`}
                >
                  <div className="truncate pr-2">
                    <p className="font-mono text-xs font-semibold truncate">{id}</p>
                    <p className="text-[11px] text-slate-400 truncate mt-0.5">{agentName}</p>
                  </div>
                  {activeRunId === id && <Radio className="w-3.5 h-3.5 text-emerald-400 shrink-0" />}
                </button>
              ))
            )}
          </div>
        </div>

        {/* Right: Detailed Run Inspection & Checkpoints (8 cols) */}
        <div className="lg:col-span-8 bg-slate-900 border border-slate-800 rounded-2xl p-6 shadow-sm">
          {!runDetails ? (
            <div className="text-center py-16 text-slate-500 text-sm">
              <Clock className="w-8 h-8 mx-auto mb-2 opacity-40" />
              Select or start a run to view real-time execution DAG and checkpoint telemetry.
            </div>
          ) : (
            <div className="space-y-6">
              {/* Run Header */}
              <div className="flex flex-wrap items-center justify-between gap-4 pb-4 border-b border-slate-800">
                <div>
                  <div className="flex items-center gap-3">
                    <h3 className="text-lg font-bold text-white font-mono">{runDetails.runId}</h3>
                    {getStatusBadge(runDetails.status)}
                    {loadingDetails && <RefreshCw className="w-3.5 h-3.5 animate-spin text-emerald-400" />}
                  </div>
                  <p className="text-xs text-slate-400 mt-1 font-mono">
                    Engine: <span className="text-emerald-400">{runDetails.engine}</span> &bull; Env: {runDetails.environment} &bull; Version: v{runDetails.agentVersion}
                  </p>
                </div>

                {/* Telemetry Metrics */}
                <div className="flex items-center gap-4 bg-slate-950 px-4 py-2 rounded-xl border border-slate-800 text-xs font-mono">
                  <div className="flex items-center gap-1.5 text-amber-400">
                    <Clock className="w-3.5 h-3.5" />
                    <span>{runDetails.durationMs}ms</span>
                  </div>
                  <div className="flex items-center gap-1.5 text-emerald-400">
                    <Coins className="w-3.5 h-3.5" />
                    <span>{runDetails.totalTokens} tokens</span>
                  </div>
                  <div className="text-slate-400 font-semibold">
                    ${runDetails.costUsd.toFixed(4)}
                  </div>
                </div>
              </div>

              {/* Prompt & Output */}
              <div className="space-y-3">
                <div>
                  <span className="text-xs font-semibold text-slate-400 block mb-1">Input Prompt:</span>
                  <div className="bg-slate-950 p-3 rounded-xl border border-slate-800 text-xs text-slate-200">
                    {runDetails.inputPrompt}
                  </div>
                </div>

                {runDetails.outputResponse && (
                  <div>
                    <span className="text-xs font-semibold text-emerald-400 block mb-1">Execution Output:</span>
                    <div className="bg-slate-950 p-3 rounded-xl border border-emerald-900/40 text-xs text-emerald-300">
                      {runDetails.outputResponse}
                    </div>
                  </div>
                )}
              </div>

              {/* Human-in-the-Loop Action Card (When Waiting Approval) */}
              {runDetails.status === 'WAITING_APPROVAL' && (
                <div className="bg-amber-950/40 border border-amber-600/50 p-5 rounded-2xl space-y-3 shadow-xl">
                  <div className="flex items-center gap-2 text-amber-300 text-sm font-bold">
                    <ShieldCheck className="w-5 h-5" />
                    Human-in-the-Loop Approval Required
                  </div>
                  <p className="text-xs text-amber-200/90 leading-relaxed">
                    This execution step triggered a sensitive financial tool (<code className="text-amber-300 font-mono">process_refund</code>). As per compliance invariants, a human operator must explicitly authorize or reject.
                  </p>

                  <div className="space-y-2">
                    <input
                      type="text"
                      value={approvalComments}
                      onChange={(e) => setApprovalComments(e.target.value)}
                      placeholder="Operator review comment..."
                      className="w-full bg-slate-950 border border-amber-700/50 rounded-xl px-3.5 py-2 text-xs text-white placeholder-slate-500 focus:outline-none"
                    />

                    {/* Quick Comment Chips */}
                    <div className="flex items-center gap-2 text-[11px] text-slate-400">
                      <span className="text-slate-500">Quick Comments:</span>
                      <button
                        onClick={() => setApprovalComments('Verified against original invoice & customer email')}
                        className="text-amber-400 hover:underline"
                      >
                        Verified invoice
                      </button>
                      <span>&bull;</span>
                      <button
                        onClick={() => setApprovalComments('Refund within authorized $200 threshold')}
                        className="text-amber-400 hover:underline"
                      >
                        Within threshold
                      </button>
                    </div>
                  </div>

                  <div className="flex items-center gap-3 pt-1">
                    <button
                      onClick={() => handleApprovalAction(true)}
                      disabled={approvalSubmitting}
                      className="px-5 py-2 bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-semibold rounded-xl flex items-center gap-1.5 transition shadow-md shadow-emerald-950/40"
                    >
                      <Check className="w-4 h-4" />
                      Approve & Resume Execution
                    </button>
                    <button
                      onClick={() => handleApprovalAction(false)}
                      disabled={approvalSubmitting}
                      className="px-5 py-2 bg-red-600 hover:bg-red-500 text-white text-xs font-semibold rounded-xl flex items-center gap-1.5 transition shadow-md shadow-red-950/40"
                    >
                      <X className="w-4 h-4" />
                      Reject Execution
                    </button>
                  </div>
                </div>
              )}

              {/* Step Checkpoints DAG */}
              <div>
                <h4 className="text-xs font-bold text-slate-300 uppercase tracking-wider mb-3">
                  Step Checkpoints & Execution Timeline
                </h4>
                <div className="space-y-2.5">
                  {runDetails.checkpoints.map((cp, idx) => (
                    <div
                      key={idx}
                      className="flex items-start gap-3 bg-slate-950 p-3.5 rounded-xl border border-slate-800/80 text-xs font-mono hover:border-slate-700 transition"
                    >
                      <div className="h-6 w-6 rounded-lg bg-slate-900 border border-slate-700 flex items-center justify-center text-emerald-400 shrink-0 font-bold text-xs">
                        {cp.stepNumber}
                      </div>
                      <div className="flex-1 min-w-0">
                        <div className="flex items-center justify-between">
                          <span className="font-semibold text-white flex items-center gap-1.5">
                            {cp.stepName}
                            <ArrowRight className="w-3 h-3 text-slate-600" />
                          </span>
                          <span className="text-[10px] text-slate-500">
                            {new Date(cp.timestamp).toLocaleTimeString()}
                          </span>
                        </div>
                        <p className="text-[11px] text-slate-400 mt-1 truncate">{cp.statePayload}</p>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
