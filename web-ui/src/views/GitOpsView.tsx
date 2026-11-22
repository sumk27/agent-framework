import React, { useState } from 'react';
import { GitBranch, RefreshCw } from 'lucide-react';
import { useGitOpsPipeline } from '../hooks/useGitOpsPipeline';
import { PipelineTab } from './gitops/PipelineTab';
import { MultiTenantTab } from './gitops/MultiTenantTab';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

interface GitOpsViewProps {
  agentName: string;
}

export const GitOpsView: React.FC<GitOpsViewProps> = ({ agentName }) => {
  const [activeSubTab, setActiveSubTab] = useState<'pipeline' | 'multi-tenant'>('pipeline');

  const {
    deployments,
    tenantRepos,
    loading,
    actionLoading,
    gitSyncing,
    gitSyncReport,
    webhookTesting,
    webhookResult,
    refresh,
    syncFromGit,
    promoteToProd,
    rebaseDev,
    setCanaryTraffic,
    rollbackAgent,
    registerTenantRepo,
    triggerWebhook,
  } = useGitOpsPipeline(agentName);

  return (
    <div className="space-y-6">
      {/* Top Banner */}
      <Card className="flex flex-col md:flex-row md:items-center justify-between gap-4 p-5">
        <div>
          <h2 className="text-xl font-bold text-white flex items-center gap-2">
            <GitBranch className="w-5 h-5 text-emerald-400" />
            GitOps Lifecycle & Multi-Tenant Multi-Repo Pipelines
          </h2>
          <p className="text-xs text-slate-400 mt-1 max-w-2xl leading-relaxed">
            Multi-tenant Git repository isolation, ArgoCD ApplicationSets, HMAC webhook signature verification, SAST automated security gates, and First-to-Prod concurrency control.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {/* Sub Tab Switcher */}
          <div className="flex bg-slate-950 p-1 rounded-xl border border-slate-800 text-xs font-mono">
            <button
              onClick={() => setActiveSubTab('pipeline')}
              className={cn(
                'px-3 py-1.5 rounded-lg transition-colors',
                activeSubTab === 'pipeline'
                  ? 'bg-emerald-500/20 text-emerald-400 font-bold border border-emerald-500/30'
                  : 'text-slate-400 hover:text-white'
              )}
            >
              Agent Pipeline
            </button>
            <button
              onClick={() => setActiveSubTab('multi-tenant')}
              className={cn(
                'px-3 py-1.5 rounded-lg transition-colors',
                activeSubTab === 'multi-tenant'
                  ? 'bg-emerald-500/20 text-emerald-400 font-bold border border-emerald-500/30'
                  : 'text-slate-400 hover:text-white'
              )}
            >
              Multi-Tenant Repos ({tenantRepos.length})
            </button>
          </div>

          <Button
            variant="secondary"
            size="sm"
            disabled={loading}
            icon={<RefreshCw className={cn('w-3.5 h-3.5', loading && 'animate-spin text-emerald-400')} />}
            onClick={refresh}
          />
        </div>
      </Card>

      {activeSubTab === 'pipeline' ? (
        <PipelineTab
          deployments={deployments}
          gitSyncReport={gitSyncReport}
          gitSyncing={gitSyncing}
          actionLoading={actionLoading}
          onSyncFromGit={syncFromGit}
          onPromote={promoteToProd}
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
