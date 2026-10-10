import React, { useState } from 'react';
import {
  ArrowLeft,
  Code2,
  MessageSquare,
  PlayCircle,
  GitBranch,
  Wrench,
  CheckCircle2,
  Lock,
  Layers,
  Cpu,
  ShieldCheck,
  Send,
  Zap,
} from 'lucide-react';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { SpecStudioView } from './SpecStudioView';
import { LiveChatView } from './LiveChatView';
import { RunInspectorView } from './RunInspectorView';
import { GitOpsView } from './GitOpsView';
import { ApiClient } from '../api/client';
import { useToast } from '../components/Toast';

export type WorkspaceTab = 'overview' | 'spec' | 'chat' | 'runs' | 'gitops';

interface AgentWorkspaceViewProps {
  agent: AgentDefinition;
  currentUser: UserProfile;
  onBack: () => void;
}

export const AgentWorkspaceView: React.FC<AgentWorkspaceViewProps> = ({
  agent,
  currentUser,
  onBack,
}) => {
  const { toast } = useToast();
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('overview');
  const [quickPrompt, setQuickPrompt] = useState('Calculate VAT for order #9021');
  const [quickTesting, setQuickTesting] = useState(false);
  const [quickResult, setQuickResult] = useState<string | null>(null);

  const perm = getAgentPermission(currentUser, agent);
  const isEditable = perm.permission === 'EDIT';

  const handleQuickTest = async () => {
    if (!quickPrompt.trim()) return;
    setQuickTesting(true);
    setQuickResult(null);
    try {
      const res = await ApiClient.createChatCompletion({
        model: agent.name,
        messages: [{ role: 'user', content: quickPrompt }],
      });
      setQuickResult(res.choices[0]?.message.content || 'Completed');
      toast({ type: 'success', title: 'Agent Responded', description: 'Quick execution successful.' });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Execution Error',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setQuickTesting(false);
    }
  };

  const tabs: { id: WorkspaceTab; label: string; icon: React.ReactNode }[] = [
    { id: 'overview', label: 'Overview', icon: <Layers className="w-3.5 h-3.5" /> },
    { id: 'spec', label: 'Specification', icon: <Code2 className="w-3.5 h-3.5" /> },
    { id: 'chat', label: 'Chat Playground', icon: <MessageSquare className="w-3.5 h-3.5" /> },
    { id: 'runs', label: 'Executions & HITL', icon: <PlayCircle className="w-3.5 h-3.5" /> },
    { id: 'gitops', label: 'Deployments', icon: <GitBranch className="w-3.5 h-3.5" /> },
  ];

  return (
    <div className="max-w-6xl mx-auto space-y-5 py-4">
      {/* Top Breadcrumb & Return Action */}
      <div className="flex items-center justify-between">
        <button
          onClick={onBack}
          className="flex items-center gap-1.5 text-xs text-slate-400 hover:text-white transition group focus:outline-none"
        >
          <ArrowLeft className="w-4 h-4 group-hover:-translate-x-0.5 transition" />
          <span>Back to All Agents</span>
        </button>

        {/* Access Level Badge */}
        {isEditable ? (
          <div className="flex items-center gap-1.5 text-xs px-3 py-1 rounded-full bg-emerald-500/10 text-emerald-300 border border-emerald-500/20 font-mono">
            <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
            <span>Editor Access &bull; {perm.reason}</span>
          </div>
        ) : (
          <div className="flex items-center gap-1.5 text-xs px-3 py-1 rounded-full bg-slate-900 text-amber-300 border border-slate-800 font-mono">
            <Lock className="w-3.5 h-3.5 text-amber-400" />
            <span>Viewer Access (Read-Only) &bull; {perm.reason}</span>
          </div>
        )}
      </div>

      {/* Agent Header Card */}
      <div className="bg-slate-900/80 border border-slate-800 rounded-2xl p-6 shadow-sm flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2.5 flex-wrap">
            <h1 className="text-xl font-bold font-mono text-white tracking-tight">{agent.name}</h1>
            <span className="text-xs font-mono px-2 py-0.5 rounded bg-slate-800 text-slate-300">
              v{agent.version}
            </span>
            {agent.environment === 'prod' ? (
              <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20">
                Production Head
              </span>
            ) : (
              <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-blue-500/10 text-blue-400 border border-blue-500/20">
                Development Branch
              </span>
            )}
          </div>
          <p className="text-xs text-slate-400 mt-1.5 max-w-2xl leading-relaxed">
            {agent.description}
          </p>
        </div>

        {/* Quick Tabs in Header */}
        <div className="flex items-center gap-1 bg-slate-950 p-1 rounded-xl border border-slate-800 text-xs shrink-0 overflow-x-auto">
          {tabs.map((tab) => {
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={`flex items-center gap-1.5 px-3 py-1.5 rounded-lg font-medium transition ${
                  isActive
                    ? 'bg-slate-800 text-white shadow-sm'
                    : 'text-slate-400 hover:text-slate-200 hover:bg-slate-900'
                }`}
              >
                {tab.icon}
                <span>{tab.label}</span>
              </button>
            );
          })}
        </div>
      </div>

      {/* Tab Contents */}
      {activeTab === 'overview' && (
        <div className="space-y-6">
          {/* Quick Summary Grid */}
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
            <div className="bg-slate-900/60 border border-slate-800 p-4 rounded-xl space-y-1">
              <span className="text-[11px] font-medium text-slate-400 flex items-center gap-1.5">
                <Cpu className="w-3.5 h-3.5 text-emerald-400" />
                Dynamic Model Classes
              </span>
              <p className="text-sm font-bold text-white font-mono mt-1">
                {agent.modelClasses.fastCheap}
              </p>
              <p className="text-[11px] text-slate-500 font-mono">
                Reasoning: {agent.modelClasses.reasoningHeavy}
              </p>
            </div>

            <div className="bg-slate-900/60 border border-slate-800 p-4 rounded-xl space-y-1">
              <span className="text-[11px] font-medium text-slate-400 flex items-center gap-1.5">
                <Wrench className="w-3.5 h-3.5 text-blue-400" />
                Configured Tools ({agent.tools.length})
              </span>
              <p className="text-sm font-bold text-white font-mono mt-1 truncate">
                {agent.tools.join(', ')}
              </p>
              <p className="text-[11px] text-slate-500 font-mono">Python AST introspection active</p>
            </div>

            <div className="bg-slate-900/60 border border-slate-800 p-4 rounded-xl space-y-1">
              <span className="text-[11px] font-medium text-slate-400 flex items-center gap-1.5">
                <ShieldCheck className="w-3.5 h-3.5 text-amber-400" />
                Governance & Governance
              </span>
              <p className="text-sm font-bold text-white font-mono mt-1">
                Owner: {agent.ownerGroup}
              </p>
              <p className="text-[11px] text-slate-500 font-mono">
                Approval Required: {agent.requireApprovalToDeploy ? 'Yes' : 'No'}
              </p>
            </div>
          </div>

          {/* Quick Interactive Prompt Runner */}
          <div className="bg-slate-900/80 border border-slate-800 p-5 rounded-2xl space-y-3">
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold text-white uppercase tracking-wider flex items-center gap-2">
                <Zap className="w-4 h-4 text-emerald-400" /> Quick Agent Probe
              </span>
              <span className="text-[11px] text-slate-400 font-mono">
                Direct /v1/chat/completions
              </span>
            </div>

            <div className="flex flex-col sm:flex-row gap-3">
              <input
                type="text"
                value={quickPrompt}
                onChange={(e) => setQuickPrompt(e.target.value)}
                placeholder="Enter prompt to quickly test agent..."
                className="flex-1 bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-xs text-white focus:outline-none focus:border-slate-700"
              />
              <button
                onClick={handleQuickTest}
                disabled={quickTesting || !quickPrompt.trim()}
                className="px-5 py-2.5 bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white font-semibold rounded-xl text-xs transition flex items-center justify-center gap-2 shrink-0 shadow-md shadow-emerald-950/30"
              >
                <Send className="w-3.5 h-3.5" />
                {quickTesting ? 'Executing...' : 'Run Quick Probe'}
              </button>
            </div>

            {quickResult && (
              <div className="p-3.5 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono space-y-1">
                <span className="text-slate-500 text-[10px] block">Response Output:</span>
                <p className="text-emerald-300 leading-relaxed">{quickResult}</p>
              </div>
            )}
          </div>
        </div>
      )}

      {activeTab === 'spec' && (
        <SpecStudioView agent={agent} currentUser={currentUser} />
      )}

      {activeTab === 'chat' && (
        <LiveChatView agentName={agent.name} />
      )}

      {activeTab === 'runs' && (
        <RunInspectorView agentName={agent.name} />
      )}

      {activeTab === 'gitops' && (
        <GitOpsView agentName={agent.name} />
      )}
    </div>
  );
};
