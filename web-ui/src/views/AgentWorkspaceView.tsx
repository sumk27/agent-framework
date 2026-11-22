import React, { useState, useEffect, useCallback } from 'react';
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
  SlidersHorizontal,
  Play,
  Terminal,
} from 'lucide-react';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { SpecStudioView } from './SpecStudioView';
import { LiveChatView } from './LiveChatView';
import { RunInspectorView } from './RunInspectorView';
import { GitOpsView } from './GitOpsView';
import { AgentModelsView } from './AgentModelsView';
import { AgentToolsView } from './AgentToolsView';
import { RunTestbenchView } from './RunTestbenchView';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

export type WorkspaceMode = 'plan' | 'run';
export type PlanSubTab = 'spec' | 'tools' | 'models' | 'gitops';
export type RunSubTab = 'chat' | 'runs' | 'testbench' | 'overview';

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
  const [currentAgent, setCurrentAgent] = useState<AgentDefinition>(agent);
  const [mode, setMode] = useState<WorkspaceMode>('plan');
  const [activePlanTab, setActivePlanTab] = useState<PlanSubTab>('spec');
  const [activeRunTab, setActiveRunTab] = useState<RunSubTab>('chat');

  useEffect(() => {
    setCurrentAgent(agent);
  }, [agent]);

  const perm = getAgentPermission(currentUser, currentAgent);
  const isEditable = perm.permission === 'EDIT';

  const handleUpdateAgentState = (updated: AgentDefinition) => {
    setCurrentAgent(updated);
    onUpdateAgent?.(updated);
  };

  const toggleMode = useCallback(() => {
    setMode((prev) => (prev === 'plan' ? 'run' : 'plan'));
  }, []);

  // Global Keyboard Shortcut: Cmd+P (or Ctrl+P) to switch between Plan and Run mode
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'p') {
        e.preventDefault();
        toggleMode();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [toggleMode]);

  const planTabs: { id: PlanSubTab; label: string; icon: React.ReactNode }[] = [
    { id: 'spec', label: 'Spec & Prompts', icon: <Code2 className="w-3.5 h-3.5" /> },
    { id: 'tools', label: 'Tools & MCPs', icon: <Wrench className="w-3.5 h-3.5" /> },
    { id: 'models', label: 'Model Routing', icon: <Cpu className="w-3.5 h-3.5" /> },
    { id: 'gitops', label: 'Deployments', icon: <GitBranch className="w-3.5 h-3.5" /> },
  ];

  const runTabs: { id: RunSubTab; label: string; icon: React.ReactNode }[] = [
    { id: 'chat', label: 'Live Playground', icon: <MessageSquare className="w-3.5 h-3.5" /> },
    { id: 'runs', label: 'Runs & Traces', icon: <PlayCircle className="w-3.5 h-3.5" /> },
    { id: 'testbench', label: 'Testbench & Sandbox', icon: <Terminal className="w-3.5 h-3.5" /> },
    { id: 'overview', label: 'Telemetry & Overview', icon: <Layers className="w-3.5 h-3.5" /> },
  ];

  return (
    <div className="max-w-6xl mx-auto space-y-4 py-2">
      {/* Retool-inspired Header & Mode Switcher */}
      <div className="space-y-3 pb-3 border-b border-zinc-800/60">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          {/* Left: Agent Identity */}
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

          {/* Right: Retool-style High-Contrast Mode Switcher */}
          <div className="flex items-center p-1 bg-zinc-900/90 border border-zinc-800/80 rounded-lg self-start sm:self-auto shadow-xs">
            <button
              type="button"
              onClick={() => setMode('plan')}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1.5 rounded-md text-xs font-medium transition cursor-pointer',
                mode === 'plan'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs border border-zinc-700/60'
                  : 'text-zinc-400 hover:text-zinc-200'
              )}
              title="Switch to Setup & Plan mode (⌘P)"
            >
              <SlidersHorizontal className="w-3.5 h-3.5 text-sky-400" />
              <span>Setup &amp; Plan</span>
              <span className="text-[10px] px-1.5 py-0.2 rounded bg-sky-950/80 text-sky-400 border border-sky-800/60 font-mono">
                BUILD
              </span>
            </button>

            <button
              type="button"
              onClick={() => setMode('run')}
              className={cn(
                'flex items-center gap-1.5 px-3 py-1.5 rounded-md text-xs font-medium transition cursor-pointer',
                mode === 'run'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs border border-zinc-700/60'
                  : 'text-zinc-400 hover:text-zinc-200'
              )}
              title="Switch to Run mode (⌘P)"
            >
              <Play className="w-3.5 h-3.5 text-emerald-400" />
              <span>Run Mode</span>
              <span className="text-[10px] px-1.5 py-0.2 rounded bg-emerald-950/80 text-emerald-400 border border-emerald-800/60 font-mono">
                LIVE
              </span>
            </button>

            <span className="text-[10px] text-zinc-500 font-mono px-1.5 hidden md:inline select-none">
              ⌘P
            </span>
          </div>
        </div>

        {/* Mode-Specific Sub-Navigation Bar */}
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 pt-1 border-t border-zinc-900">
          <div className="flex items-center gap-1 overflow-x-auto">
            {mode === 'plan' ? (
              planTabs.map((tab) => {
                const isActive = activePlanTab === tab.id;
                return (
                  <button
                    key={tab.id}
                    onClick={() => setActivePlanTab(tab.id)}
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
              })
            ) : (
              runTabs.map((tab) => {
                const isActive = activeRunTab === tab.id;
                return (
                  <button
                    key={tab.id}
                    onClick={() => setActiveRunTab(tab.id)}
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
              })
            )}
          </div>

          <div className="text-[11px] font-mono text-zinc-500 hidden md:block">
            {mode === 'plan' ? (
              <span className="flex items-center gap-1.5">
                <span className="w-1.5 h-1.5 rounded-full bg-sky-400" />
                Setup Mode: Declarative Architecture &amp; Spec Authoring
              </span>
            ) : (
              <span className="flex items-center gap-1.5">
                <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
                Run Mode: Real-Time Token Streaming &amp; Execution Traces
              </span>
            )}
          </div>
        </div>
      </div>

      {/* Mode View Contents */}
      {mode === 'plan' && (
        <div>
          {activePlanTab === 'spec' && (
            <SpecStudioView agent={currentAgent} currentUser={currentUser} />
          )}

          {activePlanTab === 'tools' && (
            <AgentToolsView
              agent={currentAgent}
              currentUser={currentUser}
              isEditable={isEditable}
              onUpdateAgent={handleUpdateAgentState}
            />
          )}

          {activePlanTab === 'models' && (
            <AgentModelsView
              agent={currentAgent}
              currentUser={currentUser}
              isEditable={isEditable}
              onUpdateAgent={handleUpdateAgentState}
            />
          )}

          {activePlanTab === 'gitops' && <GitOpsView agentName={currentAgent.name} />}
        </div>
      )}

      {mode === 'run' && (
        <div>
          {activeRunTab === 'chat' && <LiveChatView agentName={currentAgent.name} agent={currentAgent} />}

          {activeRunTab === 'runs' && <RunInspectorView agentName={currentAgent.name} />}

          {activeRunTab === 'testbench' && <RunTestbenchView agent={currentAgent} />}

          {activeRunTab === 'overview' && (
            <div className="space-y-4">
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
                  <span className="text-[11px] text-zinc-500 font-medium">Attached Tools &amp; MCPs</span>
                  <p className="text-xs font-mono font-medium text-zinc-200 mt-1">
                    {currentAgent.tools.length} Tools Configured
                  </p>
                  <p className="text-[11px] text-zinc-500 mt-0.5 truncate">
                    {currentAgent.tools.join(', ') || 'No custom tools'}
                  </p>
                </Card>

                <Card>
                  <span className="text-[11px] text-zinc-500 font-medium">Ownership &amp; RBAC</span>
                  <p className="text-xs font-medium text-zinc-200 mt-1">
                    Group: {currentAgent.ownerGroup}
                  </p>
                  <p className="text-[11px] text-zinc-500 mt-0.5">
                    Permission: {perm.permission} ({perm.reason})
                  </p>
                </Card>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
};
