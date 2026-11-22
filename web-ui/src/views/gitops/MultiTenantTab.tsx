import React, { useState } from 'react';
import {
  FolderGit2,
  Plus,
  Send,
  CheckCircle2,
  AlertTriangle,
  RefreshCw,
} from 'lucide-react';
import { TenantGitRepoConfig, GitOpsWebhookResult } from '../../api/types';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { Modal } from '../../components/ui/Modal';
import { cn } from '../../lib/utils';

interface MultiTenantTabProps {
  agentName: string;
  tenantRepos: TenantGitRepoConfig[];
  webhookTesting: boolean;
  webhookResult: GitOpsWebhookResult | null;
  onRegisterRepo: (repo: TenantGitRepoConfig) => Promise<unknown>;
  onTriggerWebhook: (
    tenantId: string,
    repoId: string,
    payload: { branch: string; commitSha: string; yamlContent: string }
  ) => Promise<unknown>;
}

export const MultiTenantTab: React.FC<MultiTenantTabProps> = ({
  agentName,
  tenantRepos,
  webhookTesting,
  webhookResult,
  onRegisterRepo,
  onTriggerWebhook,
}) => {
  const [selectedTenantFilter, setSelectedTenantFilter] = useState<string>('all');
  const [showAddRepo, setShowAddRepo] = useState(false);
  const [selectedRepoForWebhook, setSelectedRepoForWebhook] = useState<TenantGitRepoConfig | null>(null);
  const [webhookBranch, setWebhookBranch] = useState('main');
  const [webhookCommitSha, setWebhookCommitSha] = useState('a1b2c3d4');
  const [webhookSpecYaml, setWebhookSpecYaml] = useState(`cirVersion: "1.0"
metadata:
  name: "${agentName}"
  version: "1.1.0"
  environment: "production"
  author: "gitops-bot"
  description: "Multi-tenant automated spec"
model:
  primary:
    provider: "openai"
    model: "gpt-4o"
    temperature: 0.2
prompts:
  system: "You are an automated production agent."
tools:
  local:
    - name: "calculate_tax"
      description: "Calculates regional tax"
      inputSchema:
        type: "object"
        properties:
          amount:
            type: "number"
`);

  const [newRepo, setNewRepo] = useState<TenantGitRepoConfig>({
    tenantId: 'fintech',
    repoId: 'fintech-core-agents',
    gitUrl: 'https://github.com/enterprise-fintech/agents.git',
    defaultBranch: 'main',
    targetEnvironment: 'production',
    webhookSecret: 'secret_hmac_key_99',
    targetNamespace: 'fintech-prod',
    autoPromoteOnMerge: true,
    specPaths: ['agents/**.yaml'],
  });

  const uniqueTenants = Array.from(new Set(tenantRepos.map((r) => r.tenantId)));
  const filteredRepos =
    selectedTenantFilter === 'all'
      ? tenantRepos
      : tenantRepos.filter((r) => r.tenantId === selectedTenantFilter);

  const handleSaveNewRepo = async (e: React.FormEvent) => {
    e.preventDefault();
    await onRegisterRepo(newRepo);
    setShowAddRepo(false);
  };

  const handleTrigger = () => {
    if (!selectedRepoForWebhook) return;
    onTriggerWebhook(selectedRepoForWebhook.tenantId, selectedRepoForWebhook.repoId, {
      branch: webhookBranch,
      commitSha: webhookCommitSha,
      yamlContent: webhookSpecYaml,
    });
  };

  return (
    <div className="space-y-6">
      {/* Header Controls */}
      <Card className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-4">
        <div className="flex items-center gap-3">
          <FolderGit2 className="w-5 h-5 text-emerald-400" />
          <div>
            <h3 className="font-bold text-white text-sm">Tenant Repositories & ArgoCD Pipelines</h3>
            <p className="text-xs text-slate-400">Isolated Git repositories managed per tenant team.</p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <select
            value={selectedTenantFilter}
            onChange={(e) => setSelectedTenantFilter(e.target.value)}
            className="bg-slate-950 border border-slate-800 text-xs text-slate-300 rounded-lg px-2.5 py-1.5 font-mono focus:outline-none"
          >
            <option value="all">All Tenants ({tenantRepos.length})</option>
            {uniqueTenants.map((t) => (
              <option key={t} value={t}>
                Tenant: {t}
              </option>
            ))}
          </select>

          <Button
            variant="primary"
            size="sm"
            icon={<Plus className="w-3.5 h-3.5" />}
            onClick={() => setShowAddRepo(!showAddRepo)}
          >
            Connect Repo
          </Button>
        </div>
      </Card>

      {/* Add Repository Drawer / Form */}
      {showAddRepo && (
        <form onSubmit={handleSaveNewRepo} className="bg-slate-900 border border-slate-700/60 rounded-xl p-5 space-y-4 animate-scale-in">
          <h4 className="text-sm font-bold text-white flex items-center gap-2">
            <FolderGit2 className="w-4 h-4 text-emerald-400" /> Connect New Tenant Git Repository
          </h4>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3 text-xs">
            <div>
              <label className="text-slate-400 block mb-1">Tenant ID</label>
              <input
                type="text"
                value={newRepo.tenantId}
                onChange={(e) => setNewRepo({ ...newRepo, tenantId: e.target.value })}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                required
              />
            </div>
            <div>
              <label className="text-slate-400 block mb-1">Repository ID</label>
              <input
                type="text"
                value={newRepo.repoId}
                onChange={(e) => setNewRepo({ ...newRepo, repoId: e.target.value })}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                required
              />
            </div>
            <div>
              <label className="text-slate-400 block mb-1">Target Namespace</label>
              <input
                type="text"
                value={newRepo.targetNamespace}
                onChange={(e) => setNewRepo({ ...newRepo, targetNamespace: e.target.value })}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                required
              />
            </div>
            <div className="md:col-span-2">
              <label className="text-slate-400 block mb-1">Git Repository URL</label>
              <input
                type="text"
                value={newRepo.gitUrl}
                onChange={(e) => setNewRepo({ ...newRepo, gitUrl: e.target.value })}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                required
              />
            </div>
            <div>
              <label className="text-slate-400 block mb-1">Default Branch</label>
              <input
                type="text"
                value={newRepo.defaultBranch}
                onChange={(e) => setNewRepo({ ...newRepo, defaultBranch: e.target.value })}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                required
              />
            </div>
            <div>
              <label className="text-slate-400 block mb-1">HMAC Webhook Secret</label>
              <input
                type="password"
                value={newRepo.webhookSecret || ''}
                onChange={(e) => setNewRepo({ ...newRepo, webhookSecret: e.target.value })}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                placeholder="Optional SHA-256 secret"
              />
            </div>
            <div className="flex items-center gap-2 pt-6">
              <input
                type="checkbox"
                id="autoPromote"
                checked={newRepo.autoPromoteOnMerge}
                onChange={(e) => setNewRepo({ ...newRepo, autoPromoteOnMerge: e.target.checked })}
                className="accent-emerald-500 rounded"
              />
              <label htmlFor="autoPromote" className="text-slate-300 cursor-pointer">
                Auto-promote on merge to {newRepo.defaultBranch}
              </label>
            </div>
          </div>

          <div className="flex justify-end gap-2 pt-2">
            <Button variant="secondary" size="sm" type="button" onClick={() => setShowAddRepo(false)}>
              Cancel
            </Button>
            <Button variant="primary" size="sm" type="submit">
              Save Connection
            </Button>
          </div>
        </form>
      )}

      {/* Repositories Cards Grid */}
      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        {filteredRepos.map((repo) => (
          <Card
            key={repo.repoId}
            className="space-y-3 transition flex flex-col justify-between"
          >
            <div>
              <div className="flex items-center justify-between">
                <Badge variant="success" size="xs">
                  Tenant: {repo.tenantId}
                </Badge>
                {repo.autoPromoteOnMerge ? (
                  <Badge variant="success" size="xs" icon={<CheckCircle2 className="w-3 h-3" />}>
                    Auto-Promote
                  </Badge>
                ) : (
                  <Badge variant="subtle" size="xs">
                    Manual Gate
                  </Badge>
                )}
              </div>

              <h4 className="text-sm font-bold text-white font-mono mt-2 truncate">{repo.repoId}</h4>
              <p className="text-xs text-slate-400 font-mono truncate mt-0.5">{repo.gitUrl}</p>

              <div className="mt-3 space-y-1 text-[11px] font-mono text-slate-400 bg-slate-950 p-2.5 rounded-lg border border-slate-800/80">
                <div className="flex justify-between">
                  <span className="text-slate-500">Namespace:</span>
                  <span className="text-slate-200">{repo.targetNamespace}</span>
                </div>
                <div className="flex justify-between">
                  <span className="text-slate-500">Default Branch:</span>
                  <span className="text-slate-200">{repo.defaultBranch}</span>
                </div>
                <div className="flex justify-between">
                  <span className="text-slate-500">Security HMAC:</span>
                  <span className="text-emerald-400">{repo.webhookSecret ? 'Configured' : 'None'}</span>
                </div>
              </div>
            </div>

            <div className="pt-2 flex items-center gap-2">
              <Button
                variant="secondary"
                size="sm"
                className="w-full"
                icon={<Send className="w-3 h-3 text-emerald-400" />}
                onClick={() => {
                  setSelectedRepoForWebhook(repo);
                  setWebhookBranch(repo.defaultBranch);
                }}
              >
                Test Webhook
              </Button>
            </div>
          </Card>
        ))}
      </div>

      {/* Webhook Simulator Modal */}
      {selectedRepoForWebhook && (
        <Modal
          isOpen={Boolean(selectedRepoForWebhook)}
          onClose={() => setSelectedRepoForWebhook(null)}
          title={`Simulate GitOps Webhook &bull; ${selectedRepoForWebhook.tenantId}`}
          description={`Target repository: ${selectedRepoForWebhook.repoId}`}
          icon={<Send className="w-5 h-5 text-emerald-400" />}
          maxWidth="xl"
        >
          <div className="space-y-4">
            <div className="grid grid-cols-1 md:grid-cols-3 gap-3 text-xs">
              <div>
                <label className="text-slate-400 block mb-1">Target Branch</label>
                <input
                  type="text"
                  value={webhookBranch}
                  onChange={(e) => setWebhookBranch(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                />
                <span className="text-[10px] text-slate-500 mt-0.5 block">
                  Default: {selectedRepoForWebhook.defaultBranch}
                </span>
              </div>
              <div>
                <label className="text-slate-400 block mb-1">Commit SHA</label>
                <input
                  type="text"
                  value={webhookCommitSha}
                  onChange={(e) => setWebhookCommitSha(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2 text-white font-mono"
                />
              </div>
              <div>
                <label className="text-slate-400 block mb-1">Action</label>
                <Button
                  variant="primary"
                  size="md"
                  className="w-full"
                  loading={webhookTesting}
                  icon={!webhookTesting ? <RefreshCw className="w-3.5 h-3.5" /> : undefined}
                  onClick={handleTrigger}
                >
                  Dispatch Webhook
                </Button>
              </div>
            </div>

            {/* YAML Editor */}
            <div>
              <label className="text-slate-400 block mb-1 text-xs">Changed Agent Spec YAML</label>
              <textarea
                rows={8}
                value={webhookSpecYaml}
                onChange={(e) => setWebhookSpecYaml(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-3 text-slate-200 font-mono text-xs focus:outline-none"
              />
            </div>

            {/* Result Output */}
            {webhookResult && (
              <div
                className={cn(
                  'p-4 rounded-xl border font-mono text-xs space-y-2 animate-fade-in',
                  webhookResult.success
                    ? 'bg-emerald-950/20 border-emerald-500/40 text-emerald-300'
                    : 'bg-rose-950/20 border-rose-500/40 text-rose-300'
                )}
              >
                <div className="flex items-center justify-between">
                  <span className="font-bold flex items-center gap-1.5">
                    {webhookResult.success ? (
                      <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                    ) : (
                      <AlertTriangle className="w-4 h-4 text-rose-400" />
                    )}
                    Status: {webhookResult.success ? 'SYNCHRONIZED' : 'REJECTED / FAILED'}
                  </span>
                  <span>Commit: {webhookResult.commitSha}</span>
                </div>
                <p className="text-[11px]">{webhookResult.message}</p>
                {webhookResult.processedAgents.length > 0 && (
                  <div>
                    <span className="text-slate-400 block">Processed Agents:</span>
                    <ul className="list-disc list-inside">
                      {webhookResult.processedAgents.map((a, i) => (
                        <li key={i}>{a}</li>
                      ))}
                    </ul>
                  </div>
                )}
                {webhookResult.errors.length > 0 && (
                  <div>
                    <span className="text-rose-400 block font-semibold">Errors & Violations:</span>
                    <ul className="list-disc list-inside text-rose-300">
                      {webhookResult.errors.map((err, i) => (
                        <li key={i}>{err}</li>
                      ))}
                    </ul>
                  </div>
                )}
              </div>
            )}
          </div>
        </Modal>
      )}
    </div>
  );
};
