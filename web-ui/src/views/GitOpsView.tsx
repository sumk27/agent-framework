import React, { useState } from 'react';
import { GitBranch, RefreshCw } from 'lucide-react';
import { useGitOpsPipeline } from '../hooks/useGitOpsPipeline';
import { PipelineTab } from './gitops/PipelineTab';
import { MultiTenantTab } from './gitops/MultiTenantTab';
import { Button } from '../components/ui/Button';
import { cn } from '../lib/utils';

interface GitOpsViewProps {
  agentName: string;
}

export const GitOpsView: React.FC<GitOpsViewProps> = ({ agentName }) => {
  const [activeSubTab, setActiveSubTab] = useState<'pipeline' | 'multi-tenant'>('pipeline');

  const {
    deployments,
    tenantRepos,
    branches,
    pendingPromotions,
    loading,
    actionLoading,
    gitSyncing,
    gitSyncReport,
    webhookTesting,
    webhookResult,
    refresh,
    syncFromGit,
    promoteToProd,
    approvePromotion,
    rejectPromotion,
    rebaseDev,
    setCanaryTraffic,
    rollbackAgent,
    registerTenantRepo,
    triggerWebhook,
  } = useGitOpsPipeline(agentName);

  return (
    <div className="space-y-4">
      {/* Top Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-3 border-b border-zinc-800/60">
        <div>
          <h2 className="text-sm font-semibold text-zinc-100 flex items-center gap-2">
            <GitBranch className="w-3.5 h-3.5 text-zinc-400" />
            GitOps Deployments & Multi-Tenant Pipelines
          </h2>
          <p className="text-xs text-zinc-500 mt-0.5">
            Canary releases, multi-tenant repository synchronization, and automatic rollbacks.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {/* Sub Tab Switcher */}
          <div className="flex bg-zinc-950 p-0.5 rounded-lg border border-zinc-800/70 text-xs">
            <button
              onClick={() => setActiveSubTab('pipeline')}
              className={cn(
                'px-2.5 py-1 rounded text-[11px] font-medium transition',
                activeSubTab === 'pipeline'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs'
                  : 'text-zinc-500 hover:text-zinc-300'
              )}
            >
              Pipeline
            </button>
            <button
              onClick={() => setActiveSubTab('multi-tenant')}
              className={cn(
                'px-2.5 py-1 rounded text-[11px] font-medium transition',
                activeSubTab === 'multi-tenant'
                  ? 'bg-zinc-800 text-zinc-100 shadow-xs'
                  : 'text-zinc-500 hover:text-zinc-300'
              )}
            >
              Tenant Repos ({tenantRepos.length})
            </button>
          </div>

          <Button
            variant="secondary"
            size="xs"
            disabled={loading}
            icon={<RefreshCw className={cn('w-3 h-3', loading && 'animate-spin text-zinc-300')} />}
            onClick={refresh}
          />
        </div>
      </div>

      {activeSubTab === 'pipeline' ? (
        <PipelineTab
          deployments={deployments}
          gitSyncReport={gitSyncReport}
          gitSyncing={gitSyncing}
          actionLoading={actionLoading}
          branches={branches}
          pendingPromotions={pendingPromotions}
          onSyncFromGit={syncFromGit}
          onPromote={promoteToProd}
          onApprovePromotion={approvePromotion}
          onRejectPromotion={rejectPromotion}
          onRebase={rebaseDev}
          onCanaryCommit={setCanaryTraffic}
          onRollback={rollbackAgent}
        />
      ) : (
        <MultiTenantTab
          agentName={agentName}
          tenantRepos={tenantRepos}
          webhookTesting={webhookTesting}
          webhookResult={webhookResult}
          onRegisterRepo={registerTenantRepo}
          onTriggerWebhook={triggerWebhook}
        />
      )}
    </div>
  );
};
