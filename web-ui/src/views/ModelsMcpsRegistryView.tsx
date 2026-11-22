import React, { useState } from 'react';
import { Cpu, Server, Terminal, Sparkles, ShieldCheck } from 'lucide-react';
import { UserProfile } from '../api/agents';
import { ProvidersTab } from './registry/ProvidersTab';
import { McpServersTab } from './registry/McpServersTab';
import { WorkerFleetTab } from './registry/WorkerFleetTab';
import { GovernanceTab } from './registry/GovernanceTab';
import { cn } from '../lib/utils';

interface ModelsMcpsRegistryViewProps {
  currentUser: UserProfile;
}

export type RegistryTab = 'providers' | 'mcps' | 'workers' | 'governance';

export const ModelsMcpsRegistryView: React.FC<ModelsMcpsRegistryViewProps> = ({
  currentUser,
}) => {
  const [activeTab, setActiveTab] = useState<RegistryTab>('providers');

  const tabs: { id: RegistryTab; label: string; icon: React.ReactNode }[] = [
    { id: 'providers', label: 'Model Providers', icon: <Sparkles className="w-3.5 h-3.5" /> },
    { id: 'mcps', label: 'MCP Servers', icon: <Server className="w-3.5 h-3.5" /> },
    { id: 'workers', label: 'Worker Sandbox', icon: <Terminal className="w-3.5 h-3.5" /> },
    { id: 'governance', label: 'Governance & RBAC', icon: <ShieldCheck className="w-3.5 h-3.5" /> },
  ];

  return (
    <div className="max-w-6xl mx-auto space-y-5 py-2">
      {/* Title & Introduction */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 border-b border-zinc-800/60 pb-3">
        <div>
          <h1 className="text-base font-semibold text-zinc-100 tracking-tight flex items-center gap-2">
            <Cpu className="w-4 h-4 text-zinc-400" />
            Model & MCP Registry
          </h1>
          <p className="text-xs text-zinc-500 mt-0.5">
            Frontier model providers, remote MCP servers, and custom Python worker tools.
          </p>
        </div>

        {/* Tab Switcher */}
        <div className="flex items-center gap-1 overflow-x-auto">
          {tabs.map((tab) => {
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={cn(
                  'px-3 py-1.5 rounded-md text-xs font-medium transition flex items-center gap-1.5 whitespace-nowrap',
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

      {/* Tab Panels */}
      {activeTab === 'providers' && <ProvidersTab />}
      {activeTab === 'mcps' && <McpServersTab isSystemAdmin={currentUser.isSystemAdmin} />}
      {activeTab === 'workers' && <WorkerFleetTab />}
      {activeTab === 'governance' && <GovernanceTab />}
    </div>
  );
};
