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
    { id: 'providers', label: 'AI Model Providers', icon: <Sparkles className="w-3.5 h-3.5" /> },
    { id: 'mcps', label: 'MCP Servers', icon: <Server className="w-3.5 h-3.5" /> },
    { id: 'workers', label: 'Python Worker Sandbox', icon: <Terminal className="w-3.5 h-3.5" /> },
    { id: 'governance', label: 'Resource Governance & RBAC', icon: <ShieldCheck className="w-3.5 h-3.5" /> },
  ];

  return (
    <div className="max-w-6xl mx-auto space-y-6 py-6">
      {/* Title & Introduction */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 border-b border-slate-800 pb-5">
        <div>
          <h1 className="text-xl font-bold font-mono text-white tracking-tight flex items-center gap-2">
            <Cpu className="w-5 h-5 text-emerald-400" />
            Model & MCP Registry
          </h1>
          <p className="text-xs text-slate-400 mt-1">
            Cluster-wide catalog of frontier model providers, remote MCP servers, and custom Python worker tools.
          </p>
        </div>

        {/* Tab Switcher */}
        <div className="flex items-center gap-1 bg-slate-900 border border-slate-800 p-1 rounded-xl overflow-x-auto">
          {tabs.map((tab) => {
            const isActive = activeTab === tab.id;
            return (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={cn(
                  'px-3 py-1.5 rounded-lg text-xs font-medium transition flex items-center gap-1.5 whitespace-nowrap',
                  isActive
                    ? 'bg-emerald-500/10 text-emerald-300 border border-emerald-500/20'
                    : 'text-slate-400 hover:text-white'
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
