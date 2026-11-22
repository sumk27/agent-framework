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
      {/* Hero Header */}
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
        <div className="flex items-center gap-2.5 text-xs font-mono text-slate-400 shrink-0">
          <Badge variant="subtle" size="sm">
            <span className="text-white font-semibold mr-1">{agents.length}</span> Total
          </Badge>
          <Badge variant="success" size="sm" dot>
            <span className="text-white font-semibold mr-1">{prodCount}</span> In Prod
          </Badge>
          <Badge variant="info" size="sm" dot>
            <span className="text-white font-semibold mr-1">{agents.length - prodCount}</span> In Dev
          </Badge>
        </div>
      </div>

      {/* Search & Filter Bar */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        {/* Search */}
        <div className="relative flex-1 max-w-md">
          <Search className="w-4 h-4 text-slate-500 absolute left-3.5 top-1/2 -translate-y-1/2" aria-hidden="true" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search agents by name, tool, or tag..."
            aria-label="Search agents"
            className="w-full bg-slate-900/80 border border-slate-800 focus:border-slate-700 rounded-xl pl-10 pr-4 py-2 text-xs text-white placeholder-slate-500 focus-visible:ring-2 focus-visible:ring-emerald-500/50 transition shadow-sm"
          />
        </div>

        {/* Filter Pills */}
        <div className="flex items-center gap-1.5 p-1 rounded-xl bg-slate-900/60 border border-slate-800 text-xs font-medium">
          <button
            onClick={() => setFilterMode('all')}
            className={cn(
              'px-3 py-1 rounded-lg transition-colors',
              filterMode === 'all'
                ? 'bg-slate-800 text-white shadow-sm'
                : 'text-slate-400 hover:text-slate-200'
            )}
          >
            All ({agents.length})
          </button>
          <button
            onClick={() => setFilterMode('editable')}
            className={cn(
              'px-3 py-1 rounded-lg transition-colors flex items-center gap-1.5',
              filterMode === 'editable'
                ? 'bg-emerald-600/30 text-emerald-300 border border-emerald-500/40 shadow-sm'
                : 'text-slate-400 hover:text-slate-200'
            )}
          >
            <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
            Can Edit ({editableCount})
          </button>
          <button
            onClick={() => setFilterMode('readonly')}
            className={cn(
              'px-3 py-1 rounded-lg transition-colors flex items-center gap-1.5',
              filterMode === 'readonly'
                ? 'bg-slate-800 text-amber-300 border border-amber-500/40 shadow-sm'
                : 'text-slate-400 hover:text-slate-200'
            )}
          >
            <Lock className="w-3 h-3 text-amber-400" />
            Read-Only ({agents.length - editableCount})
          </button>
        </div>
      </div>

      {/* Agents Table / List */}
      <div className="bg-slate-900/70 border border-slate-800/80 rounded-2xl overflow-hidden shadow-sm divide-y divide-slate-800/60">
        {filteredAgents.length === 0 ? (
          <EmptyState
            title="No matching agents found"
            description="Try adjusting your search query or filter settings."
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
                className="group p-5 hover:bg-slate-850/60 transition-colors cursor-pointer flex flex-col md:flex-row md:items-center justify-between gap-4 focus-visible:bg-slate-850/80"
              >
                {/* Left: Agent Identity & Summary */}
                <div className="space-y-1.5 flex-1 min-w-0 pr-4">
                  <div className="flex items-center gap-2.5 flex-wrap">
                    <span className="font-mono text-sm font-bold text-white group-hover:text-emerald-400 transition flex items-center gap-2">
                      <Bot className="w-4 h-4 text-slate-500 group-hover:text-emerald-400 transition" />
                      {agent.name}
                    </span>
                    <Badge variant="outline" size="xs">
                      v{agent.version}
                    </Badge>

                    {/* Environment Badge */}
                    <Badge
                      variant={agent.environment === 'prod' ? 'success' : 'info'}
                      size="xs"
                      dot
                    >
                      {agent.environment === 'prod' ? 'Production' : 'Development'}
                    </Badge>

                    {/* Access Level Badge */}
                    {isEditable ? (
                      <Badge variant="success" size="xs" icon={<CheckCircle2 className="w-3 h-3" />}>
                        Editor
                      </Badge>
                    ) : (
                      <Badge variant="warning" size="xs" icon={<Lock className="w-3 h-3" />}>
                        Viewer
                      </Badge>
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
