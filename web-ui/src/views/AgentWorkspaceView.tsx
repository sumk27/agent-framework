import React, { useState, useEffect } from 'react';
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
import { AgentModelsView } from './AgentModelsView';
import { AgentToolsView } from './AgentToolsView';
import { ApiClient } from '../api/client';
import { useToast } from '../components/Toast';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

export type WorkspaceTab = 'overview' | 'models' | 'tools' | 'spec' | 'chat' | 'runs' | 'gitops';

interface AgentWorkspaceViewProps {
  agent: AgentDefinition;
  currentUser: UserProfile;
  onBack: () => void;
  onUpdateAgent?: (updated: AgentDefinition) => void;
}

export const AgentWorkspaceView: React.FC<AgentWorkspaceViewProps> = ({
  agent,
  currentUser,
  onBack,
  onUpdateAgent,
}) => {
  const { toast } = useToast();
  const [currentAgent, setCurrentAgent] = useState<AgentDefinition>(agent);
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('overview');
  const [quickPrompt, setQuickPrompt] = useState('Calculate VAT for order #9021');
  const [quickTesting, setQuickTesting] = useState(false);
  const [quickResult, setQuickResult] = useState<string | null>(null);

  useEffect(() => {
    setCurrentAgent(agent);
  }, [agent]);

  const perm = getAgentPermission(currentUser, currentAgent);
  const isEditable = perm.permission === 'EDIT';

  const handleUpdateAgentState = (updated: AgentDefinition) => {
    setCurrentAgent(updated);
    onUpdateAgent?.(updated);
  };

  const handleQuickTest = async () => {
    if (!quickPrompt.trim()) return;
    setQuickTesting(true);
    setQuickResult(null);
    try {
      const res = await ApiClient.createChatCompletion({
        model: currentAgent.name,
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
    { id: 'models', label: 'Models & Tuning', icon: <Cpu className="w-3.5 h-3.5" /> },
    { id: 'tools', label: 'MCPs & Tools', icon: <Wrench className="w-3.5 h-3.5" /> },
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
          className="flex items-center gap-1.5 text-xs text-slate-400 hover:text-white transition group focus-visible:ring-2 focus-visible:ring-emerald-500/50 rounded-lg p-1"
        >
          <ArrowLeft className="w-4 h-4 group-hover:-translate-x-0.5 transition" />
          <span>Back to All Agents</span>
        </button>

        {/* Access Level Badge */}
        {isEditable ? (
          <Badge variant="success" size="sm" icon={<CheckCircle2 className="w-3.5 h-3.5" />}>
            Editor Access &bull; {perm.reason}
          </Badge>
        ) : (
          <Badge variant="warning" size="sm" icon={<Lock className="w-3.5 h-3.5" />}>
            Viewer Access (Read-Only) &bull; {perm.reason}
          </Badge>
        )}
      </div>

      {/* Agent Header Card */}
      <Card className="flex flex-col md:flex-row md:items-center justify-between gap-4 p-6">
        <div>
          <div className="flex items-center gap-2.5 flex-wrap">
            <h1 className="text-xl font-bold font-mono text-white tracking-tight">{currentAgent.name}</h1>
            <Badge variant="outline" size="xs">
              v{currentAgent.version}
            </Badge>
            <Badge
              variant={currentAgent.environment === 'prod' ? 'success' : 'info'}
              size="xs"
              dot
            >
              {currentAgent.environment === 'prod' ? 'Production Head' : 'Development Branch'}
            </Badge>
          </div>
          <p className="text-xs text-slate-400 mt-1.5 max-w-2xl leading-relaxed">
            {currentAgent.description}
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
                className={cn(
                  'flex items-center gap-1.5 px-3 py-1.5 rounded-lg font-medium transition-colors',
                  isActive
                    ? 'bg-slate-800 text-white shadow-sm'
                    : 'text-slate-400 hover:text-slate-200 hover:bg-slate-900'
                )}
              >
                {tab.icon}
                <span>{tab.label}</span>
              </button>
            );
          })}
        </div>
      </Card>

      {/* Tab Contents */}
      {activeTab === 'overview' && (
        <div className="space-y-6">
          {/* Quick Summary Grid */}
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
            <Card className="space-y-1">
              <span className="text-[11px] font-medium text-slate-400 flex items-center gap-1.5">
                <Cpu className="w-3.5 h-3.5 text-emerald-400" />
                Configured Model Classes
              </span>
              <p className="text-sm font-bold text-white font-mono mt-1">
                {currentAgent.modelClasses.fastCheap}
              </p>
              <p className="text-[11px] text-slate-500 font-mono">
                Reasoning: {currentAgent.modelClasses.reasoningHeavy}
              </p>
            </Card>

            <Card className="space-y-1">
              <span className="text-[11px] font-medium text-slate-400 flex items-center gap-1.5">
                <Wrench className="w-3.5 h-3.5 text-blue-400" />
                Active Tools & MCPs ({currentAgent.tools.length})
              </span>
              <p className="text-sm font-bold text-white font-mono mt-1 truncate">
                {currentAgent.tools.join(', ')}
              </p>
              <p className="text-[11px] text-slate-500 font-mono">
                {currentAgent.mcpServers?.length || 0} MCP servers attached
              </p>
            </Card>

            <Card className="space-y-1">
              <span className="text-[11px] font-medium text-slate-400 flex items-center gap-1.5">
                <ShieldCheck className="w-3.5 h-3.5 text-amber-400" />
                Governance & RBAC
              </span>
              <p className="text-sm font-bold text-white font-mono mt-1">
                Owner: {currentAgent.ownerGroup}
              </p>
              <p className="text-[11px] text-slate-500 font-mono">
                Approval Required: {currentAgent.requireApprovalToDeploy ? 'Yes' : 'No'}
              </p>
            </Card>
          </div>

          {/* Quick Interactive Prompt Runner */}
          <Card className="space-y-3">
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
                className="flex-1 bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-xs text-white focus:border-slate-700 focus-visible:ring-2 focus-visible:ring-emerald-500/50"
              />
              <Button
                variant="primary"
                size="md"
                loading={quickTesting}
                disabled={!quickPrompt.trim()}
                icon={<Send className="w-3.5 h-3.5" />}
                onClick={handleQuickTest}
              >
                {quickTesting ? 'Executing...' : 'Run Quick Probe'}
              </Button>
            </div>

            {quickResult && (
              <div className="p-3.5 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono space-y-1 animate-fade-in">
                <span className="text-slate-500 text-[10px] block">Response Output:</span>
                <p className="text-emerald-300 leading-relaxed">{quickResult}</p>
              </div>
            )}
          </Card>
        </div>
      )}

      {activeTab === 'models' && (
        <AgentModelsView
          agent={currentAgent}
          currentUser={currentUser}
          isEditable={isEditable}
          onUpdateAgent={handleUpdateAgentState}
        />
      )}

      {activeTab === 'tools' && (
        <AgentToolsView
          agent={currentAgent}
          currentUser={currentUser}
          isEditable={isEditable}
          onUpdateAgent={handleUpdateAgentState}
        />
      )}

      {activeTab === 'spec' && (
        <SpecStudioView agent={currentAgent} currentUser={currentUser} />
      )}

      {activeTab === 'chat' && (
        <LiveChatView agentName={currentAgent.name} />
      )}

      {activeTab === 'runs' && (
        <RunInspectorView agentName={currentAgent.name} />
      )}

      {activeTab === 'gitops' && (
        <GitOpsView agentName={currentAgent.name} />
      )}
    </div>
  );
};
