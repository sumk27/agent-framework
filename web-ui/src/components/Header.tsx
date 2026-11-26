import React, { useState } from 'react';
import {
  ShieldCheck,
  ChevronRight,
  ExternalLink,
  ChevronDown,
  Layers,
  BookOpen,
  Database,
  Server,
  Cpu,
  GitBranch,
  RefreshCw,
  Check,
  Users,
  LogIn,
  LogOut,
  UserCheck,
} from 'lucide-react';
import { UserProfile, AgentDefinition } from '../api/agents';
import { useClusterHealth } from '../hooks/useClusterHealth';
import { cn } from '../lib/utils';

export type MainSection = 'agents' | 'skills' | 'models-mcps' | 'rag' | 'cluster' | 'users';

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
  onOpenLoginModal?: () => void;
  onLogout?: () => void;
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
  onOpenLoginModal,
  onLogout,
}) => {
  const { status: healthStatus } = useClusterHealth({ intervalMs: 15000 });
  const [profileMenuOpen, setProfileMenuOpen] = useState(false);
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
    { id: 'skills', label: 'Skills & Plugins', icon: <BookOpen className="w-3.5 h-3.5" /> },
    { id: 'models-mcps', label: 'Models & MCPs', icon: <Cpu className="w-3.5 h-3.5" /> },
    { id: 'rag', label: 'Knowledge', icon: <Database className="w-3.5 h-3.5" /> },
    { id: 'cluster', label: 'Cluster', icon: <Server className="w-3.5 h-3.5" /> },
    { id: 'users', label: 'Users', icon: <Users className="w-3.5 h-3.5" /> },
  ];

  return (
    <header className="border-b border-zinc-800/70 bg-zinc-950/80 backdrop-blur-md sticky top-0 z-50 select-none">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="flex items-center justify-between h-13">
          {/* Left: Brand & Breadcrumb */}
          <div className="flex items-center space-x-2.5">
            <button
              onClick={() => {
                onClearSelectedAgent();
                onSelectSection('agents');
              }}
              className="flex items-center gap-2 text-zinc-100 hover:text-white transition rounded-md p-1 focus-visible:ring-1 focus-visible:ring-zinc-400"
              aria-label="Agent Platform Home"
            >
              <div className="h-6 w-6 rounded-md bg-zinc-900 border border-zinc-800 flex items-center justify-center text-zinc-300">
                <ShieldCheck className="w-3.5 h-3.5" />
              </div>
              <span className="font-semibold text-xs tracking-tight">Agent Platform</span>
            </button>

            <span className="text-zinc-600 text-xs">/</span>

            {selectedAgent && currentSection === 'agents' ? (
              <div className="flex items-center gap-1.5 text-xs">
                <button
                  onClick={onClearSelectedAgent}
                  className="text-zinc-400 hover:text-zinc-200 transition"
                >
                  Agents
                </button>
                <ChevronRight className="w-3 h-3 text-zinc-600" />
                <span className="font-mono text-zinc-200 font-medium">{selectedAgent.name}</span>
              </div>
            ) : (
              <span className="text-xs text-zinc-400">
                {currentSection === 'agents'
                  ? 'Catalog'
                  : currentSection === 'models-mcps'
                  ? 'Models & MCPs'
                  : currentSection === 'rag'
                  ? 'Knowledge Engine'
                  : currentSection === 'cluster'
                  ? 'Cluster Topology'
                  : 'User Management & Directory'}
              </span>
            )}
          </div>

          {/* Center: Main Navigation */}
          <nav className="hidden md:flex items-center gap-1" aria-label="Main Navigation">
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
                    'flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md transition-colors',
                    isActive
                      ? 'text-zinc-100 bg-zinc-900/90 border border-zinc-800/80 shadow-xs'
                      : 'text-zinc-400 hover:text-zinc-200 hover:bg-zinc-900/40'
                  )}
                >
                  {item.icon}
                  <span>{item.label}</span>
                </button>
              );
            })}
          </nav>

          {/* Right: Clean Unified Controls */}
          <div className="flex items-center space-x-2">
            {/* Git Branch & Sync */}
            <div className="flex items-center gap-1.5 px-2 py-1 rounded-md text-[11px] font-mono border border-zinc-800/70 bg-zinc-900/40 text-zinc-400">
              <GitBranch className="w-3 h-3 text-zinc-400" />
              <span className="text-zinc-300 font-medium">{gitBranch || 'main'}</span>
              {gitCommitSha && (
                <span className="text-zinc-500 font-mono">@{gitCommitSha.substring(0, 7)}</span>
              )}
              {onSyncGit && (
                <button
                  onClick={handleSync}
                  disabled={isSyncing}
                  title="Sync agents from Git"
                  aria-label="Sync from Git"
                  className="p-0.5 text-zinc-500 hover:text-zinc-200 rounded transition disabled:opacity-50 ml-0.5"
                >
                  <RefreshCw className={cn('w-2.5 h-2.5', isSyncing && 'animate-spin text-zinc-300')} />
                </button>
              )}
            </div>

            {/* Quiet Health Dot */}
            <button
              onClick={() => onSelectSection('cluster')}
              title={`Cluster Health: ${healthStatus}`}
              className="flex items-center gap-1.5 px-2 py-1 rounded-md text-[11px] border border-zinc-800/70 bg-zinc-900/40 hover:border-zinc-700 transition"
            >
              <span
                className={cn(
                  'w-1.5 h-1.5 rounded-full',
                  healthStatus === 'UP'
                    ? 'bg-emerald-400 shadow-[0_0_6px_rgba(52,211,153,0.4)]'
                    : healthStatus === 'CHECKING'
                    ? 'bg-amber-400'
                    : 'bg-rose-400'
                )}
                aria-hidden="true"
              />
              <span className="text-zinc-400 text-[11px] hidden sm:inline">
                {healthStatus === 'UP' ? 'Online' : healthStatus === 'CHECKING' ? 'Checking' : 'Alert'}
              </span>
            </button>

            {/* Profile & Settings Menu */}
            <div className="relative">
              <button
                onClick={() => setProfileMenuOpen(!profileMenuOpen)}
                aria-expanded={profileMenuOpen}
                aria-haspopup="true"
                className="flex items-center gap-2 px-2 py-1 text-xs text-zinc-300 hover:text-white bg-zinc-900/60 hover:bg-zinc-900 rounded-md border border-zinc-800/80 transition"
                title={`Active: ${currentUser.name} (${currentUser.isSystemAdmin ? 'Admin' : currentUser.groups[0] || 'User'})`}
              >
                <div className="w-5 h-5 rounded-full bg-zinc-800 flex items-center justify-center text-[10px] font-medium text-zinc-300">
                  {currentUser.name.charAt(0)}
                </div>
                <span className="hidden sm:inline font-medium text-zinc-200">{currentUser.name}</span>
                <ChevronDown className="w-3 h-3 text-zinc-500" />
              </button>

              {profileMenuOpen && (
                <>
                  <div className="fixed inset-0 z-40" onClick={() => setProfileMenuOpen(false)} />
                  <div className="absolute right-0 mt-1.5 w-60 bg-zinc-900 border border-zinc-800 rounded-xl shadow-2xl p-2 z-50 text-xs animate-scale-in">
                    <div className="px-2.5 py-2 border-b border-zinc-800/80 mb-1">
                      <div className="flex items-center justify-between">
                        <p className="font-semibold text-zinc-100">{currentUser.name}</p>
                        {currentUser.provider && (
                          <span className="text-[9px] font-mono uppercase px-1.5 py-0.5 rounded bg-blue-500/10 text-blue-400 border border-blue-500/20">
                            {currentUser.provider}
                          </span>
                        )}
                      </div>
                      <p className="text-[11px] text-zinc-500">{currentUser.email}</p>
                      <div className="mt-1 flex items-center gap-1.5">
                        <span className="text-[10px] uppercase tracking-wider font-semibold px-1.5 py-0.5 rounded bg-zinc-800 text-zinc-300 border border-zinc-700/50">
                          {currentUser.isSystemAdmin ? 'System Admin' : currentUser.groups.join(', ')}
                        </span>
                        {gitEnvironment && (
                          <span className="text-[10px] uppercase tracking-wider font-semibold px-1.5 py-0.5 rounded bg-zinc-800 text-zinc-400 border border-zinc-700/50">
                            {gitEnvironment}
                          </span>
                        )}
                      </div>
                    </div>

                    {/* Authentication Actions */}
                    <div className="px-1 py-1 space-y-1 border-b border-zinc-800/80 mb-1">
                      {onOpenLoginModal && (
                        <button
                          onClick={() => {
                            setProfileMenuOpen(false);
                            onOpenLoginModal();
                          }}
                          className="w-full flex items-center gap-2 px-2.5 py-1.5 rounded-lg text-left text-zinc-300 hover:text-white hover:bg-zinc-800/60 transition"
                        >
                          <LogIn className="w-3.5 h-3.5 text-blue-400" />
                          <span>Sign In with Google / IdP</span>
                        </button>
                      )}
                      {onLogout && (
                        <button
                          onClick={() => {
                            setProfileMenuOpen(false);
                            onLogout();
                          }}
                          className="w-full flex items-center gap-2 px-2.5 py-1.5 rounded-lg text-left text-rose-400 hover:text-rose-300 hover:bg-rose-500/10 transition"
                        >
                          <LogOut className="w-3.5 h-3.5" />
                          <span>Sign Out</span>
                        </button>
                      )}
                    </div>

                    {/* Persona Switcher */}
                    <div className="px-2 py-1 text-[10px] font-semibold text-zinc-500 uppercase tracking-wider">
                      Switch Role Context
                    </div>
                    {userProfiles.map((user) => {
                      const isSelected = user.userId === currentUser.userId;
                      return (
                        <button
                          key={user.userId}
                          onClick={() => {
                            onChangeUser(user);
                            setProfileMenuOpen(false);
                          }}
                          className={cn(
                            'w-full flex items-center justify-between px-2.5 py-1.5 rounded-lg text-left transition',
                            isSelected
                              ? 'bg-zinc-800/80 text-white font-medium'
                              : 'text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/40'
                          )}
                        >
                          <div>
                            <p className="text-xs">{user.name}</p>
                            <p className="text-[10px] text-zinc-500">{user.isSystemAdmin ? 'Admin' : user.groups.join(', ')}</p>
                          </div>
                          {isSelected && <Check className="w-3.5 h-3.5 text-zinc-200" />}
                        </button>
                      );
                    })}

                    {/* Developer Dashboards */}
                    <div className="border-t border-zinc-800/80 mt-2 pt-1.5">
                      <div className="px-2 py-1 text-[10px] font-semibold text-zinc-500 uppercase tracking-wider">
                        Infrastructure Links
                      </div>
                      <a
                        href="http://localhost:8085"
                        target="_blank"
                        rel="noreferrer"
                        className="flex items-center justify-between px-2.5 py-1.5 rounded-lg text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/40 transition"
                      >
                        <span>Redis Commander</span>
                        <ExternalLink className="w-3 h-3 text-zinc-500" />
                      </a>
                      <a
                        href="http://localhost:8086"
                        target="_blank"
                        rel="noreferrer"
                        className="flex items-center justify-between px-2.5 py-1.5 rounded-lg text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/40 transition"
                      >
                        <span>Kafka UI</span>
                        <ExternalLink className="w-3 h-3 text-zinc-500" />
                      </a>
                    </div>
                  </div>
                </>
              )}
            </div>

            {onLogout && (
              <button
                onClick={onLogout}
                className="flex items-center gap-1.5 px-2.5 py-1 text-xs text-zinc-400 hover:text-rose-400 bg-zinc-900/60 hover:bg-rose-500/10 rounded-md border border-zinc-800/80 hover:border-rose-500/30 transition"
                title="Sign Out of Enterprise Session"
              >
                <LogOut className="w-3.5 h-3.5" />
                <span className="hidden md:inline">Sign Out</span>
              </button>
            )}
          </div>
        </div>
      </div>
    </header>
  );
};
