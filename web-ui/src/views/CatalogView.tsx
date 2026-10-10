import React, { useState } from 'react';
import {
  Users,
  Lock,
  Wrench,
  Search,
  CheckCircle2,
  Tag,
  ArrowRight,
  MessageSquare,
  ShieldCheck,
  FileCode,
  SlidersHorizontal,
} from 'lucide-react';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { TabType } from '../components/Navigation';

interface CatalogViewProps {
  agents: AgentDefinition[];
  activeAgent: string;
  onSelectAgent: (agentId: string) => void;
  currentUser: UserProfile;
  onChangeUser: (user: UserProfile) => void;
  userProfiles: UserProfile[];
  onNavigateTab: (tab: TabType) => void;
}

export const CatalogView: React.FC<CatalogViewProps> = ({
  agents,
  activeAgent,
  onSelectAgent,
  currentUser,
  onChangeUser,
  userProfiles,
  onNavigateTab,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [filterMode, setFilterMode] = useState<'all' | 'editable' | 'readonly'>('all');

  // Filter agents based on query and permission
  const filteredAgents = agents.filter((agent) => {
    const perm = getAgentPermission(currentUser, agent);
    const matchesSearch =
      agent.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
      agent.description.toLowerCase().includes(searchQuery.toLowerCase()) ||
      agent.tags.some((t) => t.toLowerCase().includes(searchQuery.toLowerCase()));

    if (!matchesSearch) return false;

    if (filterMode === 'editable') {
      return perm.permission === 'EDIT';
    }
    if (filterMode === 'readonly') {
      return perm.permission === 'READ_ONLY';
    }
    return true;
  });

  const editableCount = agents.filter(
    (a) => getAgentPermission(currentUser, a).permission === 'EDIT'
  ).length;

  return (
    <div className="space-y-6">
      {/* Top Banner: User Identity & RBAC Switcher */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-2xl flex flex-col md:flex-row md:items-center justify-between gap-4 shadow-sm">
        <div>
          <div className="flex items-center gap-2">
            <h2 className="text-xl font-bold text-white flex items-center gap-2">
              <Users className="w-5 h-5 text-emerald-400" />
              Agent Portfolio & RBAC Directory
            </h2>
            <span className="text-xs px-2.5 py-0.5 rounded-full bg-slate-800 text-slate-300 font-mono">
              {agents.length} Agents Registered
            </span>
          </div>
          <p className="text-xs text-slate-400 mt-1 max-w-2xl">
            Select an agent to inspect permissions and focus operations. Spec editing, Dev deployment, and Production promotions are dynamically unlocked based on your RBAC credentials.
          </p>
        </div>

        {/* Current User Identity Simulator */}
        <div className="flex items-center gap-3 bg-slate-950 p-2.5 rounded-xl border border-slate-800 text-xs">
          <div className="flex flex-col text-right">
            <span className="text-slate-400 text-[10px] uppercase font-bold tracking-wider">Active User Profile</span>
            <span className="text-white font-semibold font-mono">{currentUser.name}</span>
            <span className="text-slate-500 text-[10px] font-mono">Groups: {currentUser.groups.join(', ')}</span>
          </div>

          <select
            value={currentUser.userId}
            onChange={(e) => {
              const u = userProfiles.find((p) => p.userId === e.target.value);
              if (u) onChangeUser(u);
            }}
            className="bg-slate-900 border border-slate-700 text-emerald-400 font-mono text-xs px-3 py-1.5 rounded-lg focus:outline-none cursor-pointer"
          >
            {userProfiles.map((p) => (
              <option key={p.userId} value={p.userId}>
                {p.name} {p.isSystemAdmin ? '(Admin)' : `(${p.groups[0]})`}
              </option>
            ))}
          </select>
        </div>
      </div>

      {/* Filter and Search Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 bg-slate-900/60 border border-slate-800/80 p-3 rounded-xl">
        <div className="flex items-center gap-2 flex-1 max-w-md">
          <Search className="w-4 h-4 text-slate-500 shrink-0 ml-1" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search agents by name, description, or tag..."
            className="w-full bg-transparent text-xs text-white placeholder-slate-500 focus:outline-none"
          />
        </div>

        {/* Filter Pills */}
        <div className="flex items-center gap-2 text-xs">
          <SlidersHorizontal className="w-3.5 h-3.5 text-slate-500" />
          <button
            onClick={() => setFilterMode('all')}
            className={`px-3 py-1 rounded-lg font-medium transition ${
              filterMode === 'all'
                ? 'bg-slate-800 text-white'
                : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            All ({agents.length})
          </button>
          <button
            onClick={() => setFilterMode('editable')}
            className={`px-3 py-1 rounded-lg font-medium transition flex items-center gap-1 ${
              filterMode === 'editable'
                ? 'bg-emerald-600/30 text-emerald-300 border border-emerald-500/40'
                : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
            Can Edit ({editableCount})
          </button>
          <button
            onClick={() => setFilterMode('readonly')}
            className={`px-3 py-1 rounded-lg font-medium transition flex items-center gap-1 ${
              filterMode === 'readonly'
                ? 'bg-slate-800 text-amber-300 border border-amber-500/40'
                : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            <Lock className="w-3 h-3 text-amber-400" />
            Read-Only ({agents.length - editableCount})
          </button>
        </div>
      </div>

      {/* Agents Grid */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-5">
        {filteredAgents.map((agent) => {
          const perm = getAgentPermission(currentUser, agent);
          const isSelected = activeAgent === agent.id;
          const isEditable = perm.permission === 'EDIT';

          return (
            <div
              key={agent.id}
              className={`rounded-2xl border p-5 flex flex-col justify-between transition-all duration-200 relative ${
                isSelected
                  ? 'bg-slate-900 border-emerald-500/60 shadow-lg shadow-emerald-950/20 ring-1 ring-emerald-500/30'
                  : 'bg-slate-900/90 border-slate-800 hover:border-slate-700 hover:bg-slate-900'
              }`}
            >
              <div>
                {/* Header: Name, Version & Environment */}
                <div className="flex items-start justify-between gap-3 mb-2.5">
                  <div>
                    <div className="flex items-center gap-2">
                      <h3 className="text-base font-bold text-white font-mono">{agent.name}</h3>
                      <span className="text-[10px] font-mono px-2 py-0.5 rounded bg-slate-800 text-slate-300">
                        v{agent.version}
                      </span>
                    </div>
                    <span className="text-[11px] text-slate-500 font-mono mt-0.5 block">
                      Owner: <span className="text-slate-300 font-semibold">{agent.ownerGroup}</span>
                    </span>
                  </div>

                  {/* Access Badge */}
                  <div className="shrink-0">
                    {isEditable ? (
                      <span className="flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-1 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/30 shadow-sm">
                        <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
                        Edit Access
                      </span>
                    ) : (
                      <span className="flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-1 rounded-full bg-amber-500/10 text-amber-400 border border-amber-500/30 shadow-sm">
                        <Lock className="w-3.5 h-3.5 text-amber-400" />
                        Read-Only
                      </span>
                    )}
                  </div>
                </div>

                {/* Description */}
                <p className="text-xs text-slate-300 leading-relaxed line-clamp-2 mb-3">
                  {agent.description}
                </p>

                {/* Permission Rationale Note */}
                <div className="bg-slate-950 p-2.5 rounded-xl border border-slate-800/80 mb-3 text-[11px] font-mono flex items-center justify-between text-slate-400">
                  <span className="flex items-center gap-1.5 truncate">
                    <ShieldCheck className="w-3.5 h-3.5 text-emerald-400 shrink-0" />
                    <span className="truncate">{perm.reason}</span>
                  </span>
                  <span className="text-slate-500 text-[10px] uppercase font-bold shrink-0 ml-2">
                    {agent.environment}
                  </span>
                </div>

                {/* Tools & Tags */}
                <div className="space-y-2 mb-4">
                  <div className="flex items-center gap-1.5 text-[11px] text-slate-400 font-mono">
                    <Wrench className="w-3 h-3 text-amber-400 shrink-0" />
                    <span className="truncate">
                      Tools ({agent.tools.length}):{' '}
                      <span className="text-slate-300">{agent.tools.join(', ')}</span>
                    </span>
                  </div>

                  <div className="flex flex-wrap gap-1.5">
                    {agent.tags.map((tag) => (
                      <span
                        key={tag}
                        className="text-[10px] font-mono px-2 py-0.5 rounded bg-slate-950 border border-slate-800 text-slate-400 flex items-center gap-1"
                      >
                        <Tag className="w-2.5 h-2.5 text-slate-500" />
                        {tag}
                      </span>
                    ))}
                  </div>
                </div>
              </div>

              {/* Bottom Actions */}
              <div className="pt-3 border-t border-slate-800/80 flex items-center justify-between gap-3">
                <div className="flex items-center gap-2">
                  <button
                    onClick={() => {
                      onSelectAgent(agent.id);
                      onNavigateTab('chat');
                    }}
                    className="p-2 rounded-xl bg-slate-950 hover:bg-slate-800 border border-slate-800 text-slate-300 hover:text-white transition text-xs flex items-center gap-1.5"
                    title="Open Live Chat for this agent"
                  >
                    <MessageSquare className="w-3.5 h-3.5 text-emerald-400" />
                    <span>Chat</span>
                  </button>

                  <button
                    onClick={() => {
                      onSelectAgent(agent.id);
                      onNavigateTab('studio');
                    }}
                    className="p-2 rounded-xl bg-slate-950 hover:bg-slate-800 border border-slate-800 text-slate-300 hover:text-white transition text-xs flex items-center gap-1.5"
                    title="Open Spec in Studio"
                  >
                    <FileCode className="w-3.5 h-3.5 text-blue-400" />
                    <span>Spec</span>
                  </button>
                </div>

                <button
                  onClick={() => {
                    onSelectAgent(agent.id);
                    onNavigateTab('studio');
                  }}
                  className={`px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-1.5 transition shadow-sm ${
                    isSelected
                      ? 'bg-emerald-600 text-white shadow-emerald-950/30'
                      : isEditable
                      ? 'bg-slate-800 hover:bg-emerald-600 text-slate-200 hover:text-white'
                      : 'bg-slate-800 hover:bg-slate-700 text-slate-300'
                  }`}
                >
                  <span>{isSelected ? 'Active Agent' : isEditable ? 'Select & Edit' : 'Select & Inspect'}</span>
                  <ArrowRight className="w-3.5 h-3.5" />
                </button>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
