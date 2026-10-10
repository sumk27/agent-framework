import React, { useEffect, useState } from 'react';
import {
  Code2,
  MessageSquare,
  PlayCircle,
  GitBranch,
  Database,
  Activity,
  ExternalLink,
  ShieldCheck,
  CheckCircle2,
  AlertCircle,
  ChevronDown,
  LayoutGrid,
  Lock,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';

export type TabType = 'catalog' | 'studio' | 'chat' | 'runs' | 'gitops' | 'rag' | 'cluster';

interface NavigationProps {
  activeTab: TabType;
  onSelectTab: (tab: TabType) => void;
  activeAgent: AgentDefinition;
  allAgents: AgentDefinition[];
  onSelectAgent: (agentId: string) => void;
  currentUser: UserProfile;
}

export const Navigation: React.FC<NavigationProps> = ({
  activeTab,
  onSelectTab,
  activeAgent,
  allAgents,
  onSelectAgent,
  currentUser,
}) => {
  const [healthStatus, setHealthStatus] = useState<'UP' | 'DOWN' | 'CHECKING'>('CHECKING');
  const [agentDropdownOpen, setAgentDropdownOpen] = useState(false);

  useEffect(() => {
    let isMounted = true;
    const check = async () => {
      try {
        const res = await ApiClient.checkClusterHealth();
        if (isMounted) setHealthStatus(res.status === 'UP' ? 'UP' : 'DOWN');
      } catch {
        if (isMounted) setHealthStatus('DOWN');
      }
    };
    check();
    const interval = setInterval(check, 12000);
    return () => {
      isMounted = false;
      clearInterval(interval);
    };
  }, []);

  const currentPerm = getAgentPermission(currentUser, activeAgent);
  const isEditable = currentPerm.permission === 'EDIT';

  const navItems: { id: TabType; label: string; icon: React.ReactNode }[] = [
    { id: 'catalog', label: 'Agent Catalog', icon: <LayoutGrid className="w-4 h-4" /> },
    { id: 'studio', label: 'Spec Studio', icon: <Code2 className="w-4 h-4" /> },
    { id: 'chat', label: 'Live Chat', icon: <MessageSquare className="w-4 h-4" /> },
    { id: 'runs', label: 'Runs & HITL', icon: <PlayCircle className="w-4 h-4" /> },
    { id: 'gitops', label: 'GitOps & Lifecycle', icon: <GitBranch className="w-4 h-4" /> },
    { id: 'rag', label: 'Hybrid RAG', icon: <Database className="w-4 h-4" /> },
    { id: 'cluster', label: 'Cluster Observability', icon: <Activity className="w-4 h-4" /> },
  ];

  return (
    <header className="border-b border-slate-800 bg-slate-900/90 backdrop-blur-md sticky top-0 z-50 shadow-sm">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="flex items-center justify-between h-16">
          {/* Logo & Platform Name */}
          <div className="flex items-center space-x-3">
            <div className="h-9 w-9 rounded-xl bg-gradient-to-br from-emerald-500/20 to-emerald-600/10 border border-emerald-500/30 flex items-center justify-center text-emerald-400 font-bold shadow-inner">
              <ShieldCheck className="w-5 h-5 text-emerald-400" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <span className="font-bold text-white text-base tracking-tight">Agent Platform</span>
                <span className="text-[10px] uppercase font-bold tracking-wider px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20">
                  Control Plane
                </span>
              </div>
              <p className="text-[11px] text-slate-400 font-mono flex items-center gap-1.5">
                <span className="inline-block w-1.5 h-1.5 rounded-full bg-emerald-400" />
                Java 25 LTS &middot; Python 3.14 &middot; Kafka KRaft
              </p>
            </div>
          </div>

          {/* Center: Agent Switcher with Dynamic RBAC Permission Pill */}
          <div className="relative">
            <button
              onClick={() => setAgentDropdownOpen(!agentDropdownOpen)}
              className="flex items-center gap-2 bg-slate-950/80 hover:bg-slate-950 border border-slate-800 hover:border-slate-700 px-3.5 py-1.5 rounded-xl text-xs transition"
            >
              <span className="text-slate-400 font-medium">Focused:</span>
              <span className="text-emerald-400 font-mono font-semibold">{activeAgent.name}</span>

              {/* Permission Badge */}
              {isEditable ? (
                <span className="flex items-center gap-1 text-[10px] font-mono px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20">
                  <CheckCircle2 className="w-2.5 h-2.5" /> Edit
                </span>
              ) : (
                <span className="flex items-center gap-1 text-[10px] font-mono px-2 py-0.5 rounded-full bg-amber-500/10 text-amber-400 border border-amber-500/20">
                  <Lock className="w-2.5 h-2.5" /> Read-Only
                </span>
              )}

              <ChevronDown className="w-3.5 h-3.5 text-slate-400 ml-0.5" />
            </button>

            {agentDropdownOpen && (
              <>
                <div
                  className="fixed inset-0 z-40"
                  onClick={() => setAgentDropdownOpen(false)}
                />
                <div className="absolute left-0 mt-2 w-72 bg-slate-900 border border-slate-800 rounded-2xl shadow-2xl p-2 z-50 animate-in fade-in zoom-in-95">
                  <div className="flex items-center justify-between px-2.5 py-1.5 border-b border-slate-800/80">
                    <span className="text-[10px] font-bold uppercase tracking-wider text-slate-400">
                      Switch Focus Agent
                    </span>
                    <button
                      onClick={() => {
                        setAgentDropdownOpen(false);
                        onSelectTab('catalog');
                      }}
                      className="text-[10px] text-emerald-400 hover:underline"
                    >
                      View All in Catalog &rarr;
                    </button>
                  </div>

                  <div className="py-1 space-y-1">
                    {allAgents.map((ag) => {
                      const p = getAgentPermission(currentUser, ag);
                      const isSelected = activeAgent.id === ag.id;
                      const canEdit = p.permission === 'EDIT';

                      return (
                        <button
                          key={ag.id}
                          onClick={() => {
                            onSelectAgent(ag.id);
                            setAgentDropdownOpen(false);
                          }}
                          className={`w-full text-left p-2 rounded-xl text-xs font-mono transition flex items-center justify-between ${
                            isSelected
                              ? 'bg-emerald-500/10 text-emerald-400 font-bold'
                              : 'text-slate-300 hover:bg-slate-800/80 hover:text-white'
                          }`}
                        >
                          <div className="truncate pr-2">
                            <p className="truncate">{ag.name}</p>
                            <p className="text-[10px] text-slate-500 font-sans font-normal truncate">
                              Owner: {ag.ownerGroup}
                            </p>
                          </div>

                          <span
                            className={`text-[9px] px-1.5 py-0.5 rounded font-mono shrink-0 ${
                              canEdit
                                ? 'bg-emerald-950 text-emerald-400 border border-emerald-800'
                                : 'bg-slate-950 text-amber-400 border border-slate-800'
                            }`}
                          >
                            {canEdit ? 'EDIT' : 'READ'}
                          </span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              </>
            )}
          </div>

          {/* Right: Cluster Health & Quick Infra Links */}
          <div className="flex items-center space-x-2.5">
            <div className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-950/80 border border-slate-800 text-xs font-mono">
              {healthStatus === 'UP' ? (
                <>
                  <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse" />
                  <span className="text-emerald-400 font-medium">Cluster Healthy</span>
                </>
              ) : healthStatus === 'CHECKING' ? (
                <>
                  <Activity className="w-3 h-3 text-amber-400 animate-spin" />
                  <span className="text-amber-400 font-medium">Checking</span>
                </>
              ) : (
                <>
                  <AlertCircle className="w-3 h-3 text-red-400" />
                  <span className="text-red-400 font-medium">Degraded</span>
                </>
              )}
            </div>

            {/* Quick Infra Links */}
            <div className="hidden sm:flex items-center space-x-1.5 border-l border-slate-800 pl-2.5">
              <a
                href="http://localhost:8085"
                target="_blank"
                rel="noreferrer"
                className="px-2.5 py-1 text-xs text-slate-300 hover:text-white bg-slate-800/60 hover:bg-slate-800 rounded-lg border border-slate-700/50 flex items-center gap-1 transition shadow-sm"
                title="Redis Commander Web UI"
              >
                Redis <ExternalLink className="w-3 h-3 text-slate-400" />
              </a>
              <a
                href="http://localhost:8086"
                target="_blank"
                rel="noreferrer"
                className="px-2.5 py-1 text-xs text-slate-300 hover:text-white bg-slate-800/60 hover:bg-slate-800 rounded-lg border border-slate-700/50 flex items-center gap-1 transition shadow-sm"
                title="Kafka UI Web Dashboard"
              >
                Kafka <ExternalLink className="w-3 h-3 text-slate-400" />
              </a>
              <a
                href="http://localhost:8087"
                target="_blank"
                rel="noreferrer"
                className="px-2.5 py-1 text-xs text-slate-300 hover:text-white bg-slate-800/60 hover:bg-slate-800 rounded-lg border border-slate-700/50 flex items-center gap-1 transition shadow-sm"
                title="DynamoDB Admin Web Interface"
              >
                DynamoDB <ExternalLink className="w-3 h-3 text-slate-400" />
              </a>
            </div>
          </div>
        </div>

        {/* Tab Navigation */}
        <nav className="flex space-x-1 -mb-px overflow-x-auto pb-1 scrollbar-none" aria-label="Tabs">
          {navItems.map((item) => {
            const isActive = activeTab === item.id;
            return (
              <button
                key={item.id}
                onClick={() => onSelectTab(item.id)}
                className={`flex items-center gap-2 px-3.5 py-2.5 text-xs font-semibold border-b-2 whitespace-nowrap transition-all duration-150 ${
                  isActive
                    ? 'border-emerald-500 text-emerald-400 bg-emerald-500/5'
                    : 'border-transparent text-slate-400 hover:text-slate-200 hover:border-slate-700'
                }`}
              >
                {item.icon}
                <span>{item.label}</span>
              </button>
            );
          })}
        </nav>
      </div>
    </header>
  );
};
