import React, { useState, useEffect } from 'react';
import {
  ArrowLeft,
  Code2,
  MessageSquare,
  PlayCircle,
  GitBranch,
  Wrench,
  Layers,
  Cpu,
  Lock,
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
      toast({ type: 'success', title: 'Agent Responded', description: 'Execution successful.' });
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
    { id: 'models', label: 'Models', icon: <Cpu className="w-3.5 h-3.5" /> },
    { id: 'tools', label: 'Tools & MCPs', icon: <Wrench className="w-3.5 h-3.5" /> },
    { id: 'spec', label: 'Spec YAML', icon: <Code2 className="w-3.5 h-3.5" /> },
    { id: 'chat', label: 'Chat Playground', icon: <MessageSquare className="w-3.5 h-3.5" /> },
    { id: 'runs', label: 'Runs & Traces', icon: <PlayCircle className="w-3.5 h-3.5" /> },
    { id: 'gitops', label: 'Deployments', icon: <GitBranch className="w-3.5 h-3.5" /> },
  ];

  return (
    <div className="max-w-6xl mx-auto space-y-4 py-2">
      {/* Workspace Header */}
      <div className="space-y-3 pb-3 border-b border-zinc-800/60">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <button
              onClick={onBack}
              className="p-1 rounded-md text-zinc-400 hover:text-white hover:bg-zinc-900 transition focus-visible:ring-1 focus-visible:ring-zinc-400"
              title="Back to agents list"
              aria-label="Back to agents list"
            >
              <ArrowLeft className="w-4 h-4" />
            </button>

            <div>
              <div className="flex items-center gap-2 flex-wrap">
                <h1 className="text-base font-semibold text-zinc-100 font-mono tracking-tight">
                  {currentAgent.name}
                </h1>
                <span className="text-[11px] font-mono text-zinc-500">v{currentAgent.version}</span>
                <span className="flex items-center gap-1.5 text-xs text-zinc-400 ml-1">
                  <span
                    className={cn(
                      'w-1.5 h-1.5 rounded-full',
                      currentAgent.environment === 'prod' ? 'bg-emerald-400' : 'bg-zinc-500'
                    )}
                    aria-hidden="true"
                  />
                  <span className="capitalize">{currentAgent.environment}</span>
                </span>
                {!isEditable && (
                  <span className="text-[11px] text-amber-500/80 flex items-center gap-1 ml-1">
                    <Lock className="w-3 h-3" />
                    <span>Read Only</span>
                  </span>
                )}
              </div>
              <p className="text-xs text-zinc-400 mt-0.5 leading-relaxed">
                {currentAgent.description}
              </p>
            </div>
          </div>
        </div>

        {/* Linear/Vercel Style Clean Tab Bar */}
        <div className="flex items-center gap-1 overflow-x-auto pt-1">
          {tabs.map((tab) => {
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={cn(
                  'flex items-center gap-1.5 px-3 py-1.5 rounded-md text-xs font-medium transition whitespace-nowrap',
                  isActive
                    ? 'text-zinc-100 bg-zinc-900 border border-zinc-800/80 shadow-xs'
                    : 'text-zinc-400 hover:text-zinc-200 hover:bg-zinc-900/40'
                )}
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
        <div className="space-y-5">
          {/* Bento Stats Grid */}
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <Card>
              <span className="text-[11px] text-zinc-500 font-medium">Model Configuration</span>
              <p className="text-xs font-mono font-medium text-zinc-200 mt-1">
                Fast: {currentAgent.modelClasses.fastCheap}
              </p>
              <p className="text-[11px] font-mono text-zinc-500 mt-0.5">
                Reasoning: {currentAgent.modelClasses.reasoningHeavy}
              </p>
            </Card>

            <Card>
              <span className="text-[11px] text-zinc-500 font-medium">Attached Tools & MCPs</span>
              <p className="text-xs font-mono font-medium text-zinc-200 mt-1">
                {currentAgent.tools.length} Tools Configured
              </p>
              <p className="text-[11px] text-zinc-500 mt-0.5 truncate">
                {currentAgent.tools.join(', ') || 'No custom tools'}
              </p>
            </Card>

            <Card>
              <span className="text-[11px] text-zinc-500 font-medium">Ownership & RBAC</span>
              <p className="text-xs font-medium text-zinc-200 mt-1">
                Group: {currentAgent.ownerGroup}
              </p>
              <p className="text-[11px] text-zinc-500 mt-0.5">
                Permission: {perm.permission} ({perm.reason})
              </p>
            </Card>
          </div>

          {/* Quick Inference Testbench */}
          <Card className="p-4 space-y-3">
            <div className="flex items-center justify-between">
              <span className="text-xs font-medium text-zinc-200">Quick Prompt Testbench</span>
              <span className="text-[11px] text-zinc-500 font-mono">POST /v1/chat/completions</span>
            </div>

            <div className="flex flex-col sm:flex-row gap-2">
              <input
                type="text"
                value={quickPrompt}
                onChange={(e) => setQuickPrompt(e.target.value)}
                placeholder="Enter prompt..."
                className="flex-1 bg-zinc-950 border border-zinc-800/80 rounded-lg px-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-zinc-400"
              />
              <Button
                variant="primary"
                size="sm"
                loading={quickTesting}
                disabled={quickTesting || !quickPrompt.trim()}
                onClick={handleQuickTest}
              >
                Send Request
              </Button>
            </div>

            {quickResult && (
              <div className="mt-2 p-3 bg-zinc-950 border border-zinc-800/80 rounded-lg text-xs font-mono text-zinc-300 whitespace-pre-wrap">
                {quickResult}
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
        <SpecStudioView
          agent={currentAgent}
          currentUser={currentUser}
        />
      )}

      {activeTab === 'chat' && <LiveChatView agentName={currentAgent.name} />}

      {activeTab === 'runs' && <RunInspectorView agentName={currentAgent.name} />}

      {activeTab === 'gitops' && <GitOpsView agentName={currentAgent.name} />}
    </div>
  );
};
