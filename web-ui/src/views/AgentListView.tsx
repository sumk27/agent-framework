import React, { useState } from 'react';
import {
  Search,
  CheckCircle2,
  Lock,
  ChevronRight,
  Wrench,
  Bot,
} from 'lucide-react';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';

interface AgentListViewProps {
  agents: AgentDefinition[];
  onSelectAgent: (agentId: string) => void;
  currentUser: UserProfile;
}

export const AgentListView: React.FC<AgentListViewProps> = ({
  agents,
  onSelectAgent,
  currentUser,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [filterMode, setFilterMode] = useState<'all' | 'editable' | 'readonly'>('all');

  const filteredAgents = agents.filter((agent) => {
    const perm = getAgentPermission(currentUser, agent);
    const matchesSearch =
      agent.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
      agent.description.toLowerCase().includes(searchQuery.toLowerCase()) ||
      agent.tags.some((t) => t.toLowerCase().includes(searchQuery.toLowerCase())) ||
      agent.tools.some((t) => t.toLowerCase().includes(searchQuery.toLowerCase()));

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

  const prodCount = agents.filter((a) => a.environment === 'prod').length;

  return (
    <div className="max-w-6xl mx-auto space-y-6 py-4">
      {/* Hero Header (Linear / Vercel style) */}
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4 pb-4 border-b border-slate-800/80">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-white flex items-center gap-2.5">
            Agents
          </h1>
          <p className="text-xs text-slate-400 mt-1 max-w-xl leading-relaxed">
            Manage, author, test, and govern declarative agent specifications running across your cluster.
          </p>
        </div>

        {/* High-level status counters */}
        <div className="flex items-center gap-3 text-xs font-mono text-slate-400 shrink-0">
          <div className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-900 border border-slate-800">
            <span className="text-white font-semibold">{agents.length}</span> Total
          </div>
          <div className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-900 border border-slate-800">
            <span className="w-2 h-2 rounded-full bg-emerald-400" />
            <span className="text-white font-semibold">{prodCount}</span> In Prod
          </div>
          <div className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-900 border border-slate-800">
            <span className="w-2 h-2 rounded-full bg-blue-400" />
            <span className="text-white font-semibold">{agents.length - prodCount}</span> In Dev
          </div>
        </div>
      </div>

      {/* Search & Filter Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        {/* Search */}
        <div className="relative flex-1 max-w-md">
          <Search className="w-4 h-4 text-slate-500 absolute left-3.5 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search agents by name, tool, or tag..."
            className="w-full bg-slate-900/80 border border-slate-800 focus:border-slate-700 rounded-xl pl-10 pr-4 py-2 text-xs text-white placeholder-slate-500 focus:outline-none transition shadow-sm"
          />
        </div>

        {/* Filter Pills */}
        <div className="flex items-center gap-1.5 p-1 rounded-xl bg-slate-900/60 border border-slate-800 text-xs font-medium">
          <button
            onClick={() => setFilterMode('all')}
            className={`px-3 py-1 rounded-lg transition ${
              filterMode === 'all'
                ? 'bg-slate-800 text-white shadow-sm'
                : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            All ({agents.length})
          </button>
          <button
            onClick={() => setFilterMode('editable')}
            className={`px-3 py-1 rounded-lg transition flex items-center gap-1.5 ${
              filterMode === 'editable'
                ? 'bg-emerald-600/30 text-emerald-300 border border-emerald-500/40 shadow-sm'
                : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
            Can Edit ({editableCount})
          </button>
          <button
            onClick={() => setFilterMode('readonly')}
            className={`px-3 py-1 rounded-lg transition flex items-center gap-1.5 ${
              filterMode === 'readonly'
                ? 'bg-slate-800 text-amber-300 border border-amber-500/40 shadow-sm'
                : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            <Lock className="w-3 h-3 text-amber-400" />
            Read-Only ({agents.length - editableCount})
          </button>
        </div>
      </div>

      {/* Agents Table / List (Vercel & Linear Style) */}
      <div className="bg-slate-900/70 border border-slate-800/80 rounded-2xl overflow-hidden shadow-sm divide-y divide-slate-800/60">
        {filteredAgents.length === 0 ? (
          <div className="text-center py-16 text-xs text-slate-500">
            No agents found matching your query and filter criteria.
          </div>
        ) : (
          filteredAgents.map((agent) => {
            const perm = getAgentPermission(currentUser, agent);
            const isEditable = perm.permission === 'EDIT';

            return (
              <div
                key={agent.id}
                onClick={() => onSelectAgent(agent.id)}
                className="group p-5 hover:bg-slate-850/60 transition-colors cursor-pointer flex flex-col md:flex-row md:items-center justify-between gap-4"
              >
                {/* Left: Agent Identity & Summary */}
                <div className="space-y-1.5 flex-1 min-w-0 pr-4">
                  <div className="flex items-center gap-2.5 flex-wrap">
                    <span className="font-mono text-sm font-bold text-white group-hover:text-emerald-400 transition flex items-center gap-2">
                      <Bot className="w-4 h-4 text-slate-500 group-hover:text-emerald-400 transition" />
                      {agent.name}
                    </span>
                    <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-slate-800 text-slate-400">
                      v{agent.version}
                    </span>

                    {/* Environment Pill */}
                    {agent.environment === 'prod' ? (
                      <span className="flex items-center gap-1 text-[10px] font-mono px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20">
                        <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
                        Production
                      </span>
                    ) : (
                      <span className="flex items-center gap-1 text-[10px] font-mono px-2 py-0.5 rounded-full bg-blue-500/10 text-blue-400 border border-blue-500/20">
                        <span className="w-1.5 h-1.5 rounded-full bg-blue-400" />
                        Development
                      </span>
                    )}

                    {/* Access Level Pill */}
                    {isEditable ? (
                      <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-300 border border-emerald-500/30 flex items-center gap-1">
                        <CheckCircle2 className="w-3 h-3 text-emerald-400" />
                        Editor
                      </span>
                    ) : (
                      <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-slate-800 text-amber-300/90 border border-slate-700 flex items-center gap-1">
                        <Lock className="w-3 h-3 text-amber-400" />
                        Viewer
                      </span>
                    )}
                  </div>

                  <p className="text-xs text-slate-400 leading-relaxed truncate max-w-2xl">
                    {agent.description}
                  </p>

                  {/* Metadata Chips: Tools, Owner */}
                  <div className="flex items-center gap-3 pt-1 text-[11px] text-slate-500 font-mono">
                    <span>Owner: <span className="text-slate-400">{agent.ownerGroup}</span></span>
                    <span>&bull;</span>
                    <span className="flex items-center gap-1">
                      <Wrench className="w-3 h-3 text-slate-500" />
                      {agent.tools.length} Tools ({agent.tools.slice(0, 2).join(', ')}{agent.tools.length > 2 ? '...' : ''})
                    </span>
                    <span>&bull;</span>
                    <span>Model: <span className="text-slate-400">{agent.modelClasses.fastCheap}</span></span>
                  </div>
                </div>

                {/* Right: Action */}
                <div className="shrink-0 flex items-center gap-3">
                  <span className="text-xs font-semibold text-slate-400 group-hover:text-emerald-400 flex items-center gap-1 transition">
                    <span>Open Workspace</span>
                    <ChevronRight className="w-4 h-4 group-hover:translate-x-0.5 transition" />
                  </span>
                </div>
              </div>
            );
          })
        )}
      </div>
    </div>
  );
};
