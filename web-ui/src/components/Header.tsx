import React, { useState } from 'react';
import {
  ShieldCheck,
  ChevronRight,
  ExternalLink,
  ChevronDown,
  CheckCircle2,
  AlertCircle,
  Activity,
  Layers,
  Database,
  Server,
  Cpu,
  GitBranch,
  RefreshCw,
} from 'lucide-react';
import { UserProfile, AgentDefinition } from '../api/agents';
import { useClusterHealth } from '../hooks/useClusterHealth';
import { Badge } from './ui/Badge';
import { cn } from '../lib/utils';

export type MainSection = 'agents' | 'models-mcps' | 'rag' | 'cluster';

interface HeaderProps {
  currentSection: MainSection;
  onSelectSection: (section: MainSection) => void;
  selectedAgent: AgentDefinition | null;
  onClearSelectedAgent: () => void;
  currentUser: UserProfile;
  onChangeUser: (user: UserProfile) => void;
  userProfiles: UserProfile[];
  gitBranch?: string;
  gitEnvironment?: string;
  gitCommitSha?: string;
  onSyncGit?: () => Promise<void>;
}

export const Header: React.FC<HeaderProps> = ({
  currentSection,
  onSelectSection,
  selectedAgent,
  onClearSelectedAgent,
  currentUser,
  onChangeUser,
  userProfiles,
  gitBranch,
  gitEnvironment,
  gitCommitSha,
  onSyncGit,
}) => {
  const { status: healthStatus } = useClusterHealth({ intervalMs: 15000 });
  const [userDropdownOpen, setUserDropdownOpen] = useState(false);
  const [infraDropdownOpen, setInfraDropdownOpen] = useState(false);
  const [isSyncing, setIsSyncing] = useState(false);

  const handleSync = async () => {
    if (!onSyncGit || isSyncing) return;
    setIsSyncing(true);
    try {
      await onSyncGit();
    } finally {
      setIsSyncing(false);
    }
  };

  const navItems: { id: MainSection; label: string; icon: React.ReactNode }[] = [
    { id: 'agents', label: 'Agents', icon: <Layers className="w-3.5 h-3.5" /> },
    { id: 'models-mcps', label: 'Models & MCPs', icon: <Cpu className="w-3.5 h-3.5" /> },
    { id: 'rag', label: 'Knowledge (RAG)', icon: <Database className="w-3.5 h-3.5" /> },
    { id: 'cluster', label: 'Cluster & Infra', icon: <Server className="w-3.5 h-3.5" /> },
  ];

  return (
    <header className="border-b border-slate-800/80 bg-slate-950/80 backdrop-blur-md sticky top-0 z-50">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="flex items-center justify-between h-14">
          {/* Left: Brand & Breadcrumb */}
          <div className="flex items-center space-x-3">
            <button
              onClick={() => {
                onClearSelectedAgent();
                onSelectSection('agents');
              }}
              className="flex items-center gap-2.5 text-white hover:text-emerald-400 transition group focus-visible:ring-2 focus-visible:ring-emerald-500/50 rounded-lg p-0.5"
              aria-label="Agent Platform Home"
            >
              <div className="h-7 w-7 rounded-lg bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center text-emerald-400 font-bold group-hover:border-emerald-500/50 transition">
                <ShieldCheck className="w-4 h-4 text-emerald-400" />
              </div>
              <span className="font-semibold text-sm tracking-tight text-slate-100">Agent Platform</span>
            </button>

            {/* Breadcrumb separator */}
            <ChevronRight className="w-4 h-4 text-slate-600 shrink-0" aria-hidden="true" />

            {selectedAgent && currentSection === 'agents' ? (
              <div className="flex items-center gap-2">
                <button
                  onClick={onClearSelectedAgent}
                  className="text-xs text-slate-400 hover:text-white transition"
                >
                  Agents
                </button>
                <ChevronRight className="w-3.5 h-3.5 text-slate-600" aria-hidden="true" />
                <Badge variant="success" size="xs">
                  {selectedAgent.name}
                </Badge>
              </div>
            ) : (
              <span className="text-xs text-slate-400 font-medium capitalize">
                {currentSection === 'agents'
                  ? 'All Agents'
                  : currentSection === 'models-mcps'
                  ? 'Models & MCPs'
                  : currentSection === 'rag'
                  ? 'Knowledge (RAG)'
                  : 'Cluster Topology'}
              </span>
            )}
          </div>

          {/* Center: Main Section Navigation */}
          <nav className="hidden md:flex items-center space-x-1" aria-label="Main Navigation">
            {navItems.map((item) => {
              const isActive = currentSection === item.id;
              return (
                <button
                  key={item.id}
                  onClick={() => {
                    onClearSelectedAgent();
                    onSelectSection(item.id);
                  }}
                  className={cn(
                    'flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-lg transition-colors',
                    isActive
                      ? 'text-white bg-slate-900 border border-slate-800'
                      : 'text-slate-400 hover:text-slate-200 hover:bg-slate-900/50'
                  )}
                >
                  {item.icon}
                  <span>{item.label}</span>
                </button>
              );
            })}
          </nav>

          {/* Right: Cluster Status, Infra Tools & User Switcher */}
          <div className="flex items-center space-x-2.5">
            {/* Git Branch & GitOps Sync Control */}
            <div className="flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs font-mono border border-slate-800/80 bg-slate-900/50">
              <div className="flex items-center gap-1.5 text-slate-300">
                <GitBranch className="w-3.5 h-3.5 text-emerald-400" />
                <span className="text-[11px] font-semibold text-emerald-400">{gitBranch || 'main'}</span>
                {gitCommitSha && (
                  <span className="text-[10px] text-slate-500 font-mono">@{gitCommitSha.substring(0, 7)}</span>
                )}
                {gitEnvironment && (
                  <Badge
                    variant={gitEnvironment === 'prod' ? 'warning' : 'info'}
                    size="xs"
                    className="uppercase tracking-wider font-bold"
                  >
                    {gitEnvironment}
                  </Badge>
                )}
              </div>
              <button
                onClick={handleSync}
                disabled={isSyncing}
                title="Sync declarative Agent specs from Git repository directly into in-memory / Redis cache"
                aria-label="Sync from Git"
                className="p-1 text-slate-400 hover:text-white hover:bg-slate-800 rounded transition disabled:opacity-50 ml-1"
              >
                <RefreshCw className={cn('w-3 h-3', isSyncing && 'animate-spin text-emerald-400')} />
              </button>
            </div>

            {/* System Status Indicator */}
            <button
              onClick={() => onSelectSection('cluster')}
              title="Click to view Cluster Health & Observability"
              className="flex items-center gap-1.5 px-2.5 py-1 rounded-lg text-xs font-mono text-slate-400 border border-slate-800/80 bg-slate-900/50 hover:border-slate-700 transition"
            >
              {healthStatus === 'UP' ? (
                <>
                  <span className="w-2 h-2 rounded-full bg-emerald-400" aria-hidden="true" />
                  <span className="text-[11px] text-slate-300">Operational</span>
                </>
              ) : healthStatus === 'CHECKING' ? (
                <>
                  <Activity className="w-3 h-3 text-amber-400 animate-spin" aria-hidden="true" />
                  <span className="text-[11px] text-slate-400">Checking</span>
                </>
              ) : (
                <>
                  <AlertCircle className="w-3 h-3 text-rose-400" aria-hidden="true" />
                  <span className="text-[11px] text-rose-400">Offline</span>
                </>
              )}
            </button>

            {/* Quick Infra Tools Dropdown */}
            <div className="relative">
              <button
                onClick={() => setInfraDropdownOpen(!infraDropdownOpen)}
                aria-expanded={infraDropdownOpen}
                aria-haspopup="true"
                className="flex items-center gap-1 px-2.5 py-1 text-xs text-slate-400 hover:text-slate-200 bg-slate-900/50 hover:bg-slate-900 rounded-lg border border-slate-800/80 transition"
                title="Infrastructure Dashboards"
              >
                <span>Infra UIs</span>
                <ChevronDown className="w-3 h-3 text-slate-500" />
              </button>

              {infraDropdownOpen && (
                <>
                  <div className="fixed inset-0 z-40" onClick={() => setInfraDropdownOpen(false)} />
                  <div className="absolute right-0 mt-2 w-52 bg-slate-900 border border-slate-800 rounded-xl shadow-2xl p-1.5 z-50 text-xs animate-scale-in">
                    <div className="px-2.5 py-1.5 text-[10px] font-bold uppercase tracking-wider text-slate-500 border-b border-slate-800/80">
                      External Dashboards
                    </div>
                    <a
                      href="http://localhost:8085"
                      target="_blank"
                      rel="noreferrer"
                      onClick={() => setInfraDropdownOpen(false)}
                      className="flex items-center justify-between p-2 rounded-lg text-slate-300 hover:text-white hover:bg-slate-800/80 transition"
                    >
                      <span>Redis Commander</span>
                      <ExternalLink className="w-3 h-3 text-slate-500" />
                    </a>
                    <a
                      href="http://localhost:8086"
                      target="_blank"
                      rel="noreferrer"
                      onClick={() => setInfraDropdownOpen(false)}
                      className="flex items-center justify-between p-2 rounded-lg text-slate-300 hover:text-white hover:bg-slate-800/80 transition"
                    >
                      <span>Kafka UI</span>
                      <ExternalLink className="w-3 h-3 text-slate-500" />
                    </a>
                    <a
                      href="http://localhost:8087"
                      target="_blank"
                      rel="noreferrer"
                      onClick={() => setInfraDropdownOpen(false)}
                      className="flex items-center justify-between p-2 rounded-lg text-slate-300 hover:text-white hover:bg-slate-800/80 transition"
                    >
                      <span>DynamoDB Admin</span>
                      <ExternalLink className="w-3 h-3 text-slate-500" />
                    </a>
                  </div>
                </>
              )}
            </div>

            {/* User Profile Avatar & Switcher */}
            <div className="relative">
              <button
                onClick={() => setUserDropdownOpen(!userDropdownOpen)}
                aria-expanded={userDropdownOpen}
                aria-haspopup="true"
                className="flex items-center gap-2 pl-2 pr-2.5 py-1 bg-slate-900 hover:bg-slate-800 rounded-lg border border-slate-800 text-xs text-slate-200 transition focus-visible:ring-2 focus-visible:ring-emerald-500/50"
              >
                <div className="w-5 h-5 rounded-full bg-emerald-500/20 text-emerald-400 border border-emerald-500/30 flex items-center justify-center text-[10px] font-bold font-mono">
                  {currentUser.name.charAt(0)}
                </div>
                <span className="font-medium text-xs hidden sm:inline">{currentUser.name.split(' ')[0]}</span>
                <ChevronDown className="w-3 h-3 text-slate-500" />
              </button>

              {userDropdownOpen && (
                <>
                  <div className="fixed inset-0 z-40" onClick={() => setUserDropdownOpen(false)} />
                  <div className="absolute right-0 mt-2 w-64 bg-slate-900 border border-slate-800 rounded-xl shadow-2xl p-2 z-50 text-xs animate-scale-in">
                    <div className="p-2 border-b border-slate-800/80 mb-1">
                      <p className="font-semibold text-white">{currentUser.name}</p>
                      <p className="text-[11px] text-slate-400 font-mono mt-0.5">{currentUser.email}</p>
                      <p className="text-[10px] text-slate-500 mt-1 font-mono">
                        Roles: {currentUser.groups.join(', ')} {currentUser.isSystemAdmin && '(Superadmin)'}
                      </p>
                    </div>

                    <div className="px-2 py-1 text-[10px] uppercase font-bold text-slate-500 tracking-wider">
                      Switch Persona (RBAC Test)
                    </div>

                    {userProfiles.map((p) => (
                      <button
                        key={p.userId}
                        onClick={() => {
                          onChangeUser(p);
                          setUserDropdownOpen(false);
                        }}
                        className={cn(
                          'w-full text-left p-2 rounded-lg text-xs transition flex items-center justify-between',
                          currentUser.userId === p.userId
                            ? 'bg-emerald-500/10 text-emerald-400 font-semibold'
                            : 'text-slate-300 hover:bg-slate-800/80 hover:text-white'
                        )}
                      >
                        <div>
                          <p>{p.name}</p>
                          <p className="text-[10px] text-slate-500 font-mono">{p.groups[0] || 'admin'}</p>
                        </div>
                        {currentUser.userId === p.userId && (
                          <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400 shrink-0" />
                        )}
                      </button>
                    ))}
                  </div>
                </>
              )}
            </div>
          </div>
        </div>
      </div>
    </header>
  );
};
