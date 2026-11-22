import React, { useState } from 'react';
import {
  Search,
  ChevronRight,
  Wrench,
  Bot,
  Lock,
} from 'lucide-react';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { Badge } from '../components/ui/Badge';
import { EmptyState } from '../components/ui/EmptyState';
import { cn } from '../lib/utils';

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
  const [filterMode, setFilterMode] = useState<'all' | 'prod' | 'dev'>('all');

  const filteredAgents = agents.filter((agent) => {
    const matchesSearch =
      agent.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
      agent.description.toLowerCase().includes(searchQuery.toLowerCase()) ||
      agent.tags.some((t) => t.toLowerCase().includes(searchQuery.toLowerCase())) ||
      agent.tools.some((t) => t.toLowerCase().includes(searchQuery.toLowerCase()));

    if (!matchesSearch) return false;

    if (filterMode === 'prod') {
      return agent.environment === 'prod';
    }
    if (filterMode === 'dev') {
      return agent.environment !== 'prod';
    }
    return true;
  });

  const prodCount = agents.filter((a) => a.environment === 'prod').length;
  const devCount = agents.length - prodCount;

  return (
    <div className="max-w-6xl mx-auto space-y-5 py-2">
      {/* Top Action Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-3 border-b border-zinc-800/60">
        <div>
          <h1 className="text-base font-semibold text-zinc-100 tracking-tight">Agents</h1>
          <p className="text-xs text-zinc-500 mt-0.5">
            Declarative agent specifications running across the cluster.
          </p>
        </div>

        {/* Search & Segmented Filter */}
        <div className="flex items-center gap-2">
          <div className="relative">
            <Search className="w-3.5 h-3.5 text-zinc-500 absolute left-3 top-1/2 -translate-y-1/2" aria-hidden="true" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Filter agents..."
              aria-label="Filter agents"
              className="bg-zinc-900/60 border border-zinc-800/70 focus:border-zinc-700 rounded-lg pl-8 pr-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-zinc-400 w-48 sm:w-64 transition"
            />
          </div>

          <div className="flex items-center p-0.5 rounded-lg bg-zinc-900/60 border border-zinc-800/70 text-xs">
            <button
              onClick={() => setFilterMode('all')}
              className={cn(
                'px-2.5 py-1 rounded-md text-[11px] font-medium transition',
                filterMode === 'all'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs'
                  : 'text-zinc-400 hover:text-zinc-200'
              )}
            >
              All ({agents.length})
            </button>
            <button
              onClick={() => setFilterMode('prod')}
              className={cn(
                'px-2.5 py-1 rounded-md text-[11px] font-medium transition',
                filterMode === 'prod'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs'
                  : 'text-zinc-400 hover:text-zinc-200'
              )}
            >
              Prod ({prodCount})
            </button>
            <button
              onClick={() => setFilterMode('dev')}
              className={cn(
                'px-2.5 py-1 rounded-md text-[11px] font-medium transition',
                filterMode === 'dev'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs'
                  : 'text-zinc-400 hover:text-zinc-200'
              )}
            >
              Dev ({devCount})
            </button>
          </div>
        </div>
      </div>

      {/* Agents List */}
      <div className="border border-zinc-800/70 rounded-xl overflow-hidden divide-y divide-zinc-800/50 bg-zinc-900/20">
        {filteredAgents.length === 0 ? (
          <EmptyState
            title="No matching agents"
            description="Adjust your search query or filter selection."
          />
        ) : (
          filteredAgents.map((agent) => {
            const perm = getAgentPermission(currentUser, agent);
            const isEditable = perm.permission === 'EDIT';

            return (
              <div
                key={agent.id}
                onClick={() => onSelectAgent(agent.id)}
                role="button"
                tabIndex={0}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    onSelectAgent(agent.id);
                  }
                }}
                className="group px-4 py-3.5 hover:bg-zinc-900/60 transition cursor-pointer flex flex-col md:flex-row md:items-center justify-between gap-3 focus-visible:bg-zinc-900/70"
              >
                {/* Left: Identity & Description */}
                <div className="space-y-1 flex-1 min-w-0 pr-4">
                  <div className="flex items-center gap-2">
                    <Bot className="w-3.5 h-3.5 text-zinc-500 group-hover:text-zinc-300 transition shrink-0" />
                    <span className="font-mono text-xs font-semibold text-zinc-200 group-hover:text-white transition">
                      {agent.name}
                    </span>
                    <span className="text-[11px] font-mono text-zinc-500">v{agent.version}</span>

                    {/* Quiet Status Dot */}
                    <span className="flex items-center gap-1.5 ml-1">
                      <span
                        className={cn(
                          'w-1.5 h-1.5 rounded-full',
                          agent.environment === 'prod' ? 'bg-emerald-400' : 'bg-zinc-500'
                        )}
                        aria-hidden="true"
                      />
                      <span className="text-[11px] text-zinc-400 capitalize">
                        {agent.environment}
                      </span>
                    </span>

                    {!isEditable && (
                      <span className="text-[11px] text-amber-500/80 flex items-center gap-1 ml-1" title="Read Only">
                        <Lock className="w-3 h-3" />
                        <span>Read Only</span>
                      </span>
                    )}
                  </div>

                  <p className="text-xs text-zinc-400 leading-relaxed truncate max-w-2xl">
                    {agent.description}
                  </p>

                  <div className="flex items-center gap-3 text-[11px] text-zinc-500 font-mono">
                    <span>{agent.ownerGroup}</span>
                    <span>&bull;</span>
                    <span className="flex items-center gap-1">
                      <Wrench className="w-3 h-3 text-zinc-500" />
                      {agent.tools.length} Tools
                    </span>
                    <span>&bull;</span>
                    <span>{agent.modelClasses.fastCheap}</span>
                  </div>
                </div>

                {/* Right: Chevron */}
                <div className="shrink-0 flex items-center gap-2 text-zinc-500 group-hover:text-zinc-300 transition">
                  <span className="text-xs hidden md:inline">Open</span>
                  <ChevronRight className="w-3.5 h-3.5 group-hover:translate-x-0.5 transition" />
                </div>
              </div>
            );
          })
        )}
      </div>
    </div>
  );
};
