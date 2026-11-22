import { useState, useEffect, useCallback } from 'react';
import { ApiClient } from '../api/client';
import {
  DeploymentsResponse,
  TenantGitRepoConfig,
  GitOpsWebhookResult,
  GitSyncReport,
} from '../api/types';
import { useToast } from '../components/Toast';

const DEFAULT_REPOS: TenantGitRepoConfig[] = [
  {
    tenantId: 'fintech',
    repoId: 'fintech-core-agents',
    gitUrl: 'https://github.com/enterprise-fintech/agents.git',
    defaultBranch: 'main',
    targetEnvironment: 'production',
    webhookSecret: 'secret_fintech_token_99',
    targetNamespace: 'fintech-prod',
    autoPromoteOnMerge: true,
    specPaths: ['agents/**.yaml'],
    metadata: { costCenter: 'FIN-102', classification: 'PCI-DSS' },
  },
  {
    tenantId: 'healthcare',
    repoId: 'health-clinical-agents',
    gitUrl: 'https://github.com/enterprise-health/clinical-agents.git',
    defaultBranch: 'main',
    targetEnvironment: 'production',
    webhookSecret: 'secret_health_token_42',
    targetNamespace: 'healthcare-hipaa',
    autoPromoteOnMerge: true,
    specPaths: ['agents/**.yaml'],
    metadata: { costCenter: 'HLT-501', classification: 'HIPAA' },
  },
  {
    tenantId: 'support',
    repoId: 'support-ops-agents',
    gitUrl: 'https://github.com/enterprise-support/ops-agents.git',
    defaultBranch: 'main',
    targetEnvironment: 'dev',
    webhookSecret: 'secret_support_token_11',
    targetNamespace: 'support-dev',
    autoPromoteOnMerge: false,
    specPaths: ['specs/**.yaml'],
    metadata: { costCenter: 'SUP-200' },
  },
];

export function useGitOpsPipeline(agentName: string) {
  const { toast } = useToast();
  const [deployments, setDeployments] = useState<DeploymentsResponse | null>(null);
  const [tenantRepos, setTenantRepos] = useState<TenantGitRepoConfig[]>(DEFAULT_REPOS);
  const [loading, setLoading] = useState(false);
  const [actionLoading, setActionLoading] = useState(false);
  const [gitSyncing, setGitSyncing] = useState(false);
  const [gitSyncReport, setGitSyncReport] = useState<GitSyncReport | null>(null);
  const [webhookTesting, setWebhookTesting] = useState(false);
  const [webhookResult, setWebhookResult] = useState<GitOpsWebhookResult | null>(null);

  const fetchDeployments = useCallback(async () => {
    setLoading(true);
    try {
      const data = await ApiClient.getDeployments(agentName);
      setDeployments(data);
    } catch (err) {
      console.warn('Failed to load deployments for', agentName, err);
    } finally {
      setLoading(false);
    }
  }, [agentName]);

  const fetchTenantRepos = useCallback(async () => {
    try {
      const repos = await ApiClient.listTenantRepos();
      if (repos && repos.length > 0) {
        setTenantRepos(repos);
      }
    } catch {
      // defaults preserved
    }
  }, []);

  useEffect(() => {
    fetchDeployments();
    fetchTenantRepos();
  }, [fetchDeployments, fetchTenantRepos]);

  const syncFromGit = useCallback(
    async (branch: string, env: string) => {
      setGitSyncing(true);
      try {
        const report = await ApiClient.syncFromGit(branch, env);
        setGitSyncReport(report);
        toast({
          type: 'success',
          title: 'Git Ingestion Complete',
          description: `Synced ${report.agentsLoaded} agents from branch '${report.branch}' into in-memory/Redis caches.`,
        });
        await fetchDeployments();
        return report;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Git Sync Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setGitSyncing(false);
      }
    },
    [toast, fetchDeployments]
  );

  const promoteToProd = useCallback(
    async (branch: string) => {
      setActionLoading(true);
      try {
        const res = await ApiClient.promoteToProd(agentName, branch);
        toast({
          type: 'success',
          title: 'Promoted to Production',
          description: `Version ${res.version} is now active prodHead. First-to-prod lock acquired.`,
        });
        await fetchDeployments();
        return res;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Promotion Conflict or Gate Failure',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setActionLoading(false);
      }
    },
    [agentName, toast, fetchDeployments]
  );

  const rebaseDev = useCallback(
    async (branch: string) => {
      setActionLoading(true);
      try {
        const res = await ApiClient.rebaseDev(agentName, branch);
        toast({
          type: 'info',
          title: 'Dev Branch Rebased',
          description: `Branch ${res.branch} rebased onto prodHead (base: ${res.newBaseVersion || 'v1.0.0'}).`,
        });
        await fetchDeployments();
        return res;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Rebase Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setActionLoading(false);
      }
    },
    [agentName, toast, fetchDeployments]
  );

  const setCanaryTraffic = useCallback(
    async (percentage: number) => {
      try {
        if (percentage <= 0) {
          await ApiClient.removeCanaryTraffic(agentName);
          toast({
            type: 'info',
            title: 'Canary Disabled',
            description: `Traffic routed 100% to active production head for ${agentName}.`,
          });
        } else {
          await ApiClient.setCanaryTraffic(agentName, percentage);
          toast({
            type: 'success',
            title: 'Canary Traffic Updated',
            description: `Canary allocation set to ${percentage}% on ${agentName}.`,
          });
        }
      } catch (err) {
        toast({
          type: 'error',
          title: 'Canary Configuration Failed',
          description: err instanceof Error ? err.message : String(err),
        });
      }
    },
    [agentName, toast]
  );

  const rollbackAgent = useCallback(
    async (targetVersion: string) => {
      setActionLoading(true);
      try {
        const res = await ApiClient.rollbackAgent(agentName, targetVersion);
        toast({
          type: 'info',
          title: 'Production Rolled Back',
          description: `Production head atomically rolled back to ${res.version}. Canary cleared.`,
        });
        await fetchDeployments();
        return res;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Rollback Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setActionLoading(false);
      }
    },
    [agentName, toast, fetchDeployments]
  );

  const registerTenantRepo = useCallback(
    async (repo: TenantGitRepoConfig) => {
      try {
        await ApiClient.registerTenantRepo(repo);
        setTenantRepos((prev) => [...prev.filter((r) => r.repoId !== repo.repoId), repo]);
        toast({
          type: 'success',
          title: 'Tenant Repo Connected',
          description: `Repository ${repo.repoId} registered for tenant '${repo.tenantId}'.`,
        });
      } catch (err) {
        toast({
          type: 'error',
          title: 'Registration Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      }
    },
    [toast]
  );

  const triggerWebhook = useCallback(
    async (tenantId: string, repoId: string, payload: { branch: string; commitSha: string; yamlContent: string }) => {
      setWebhookTesting(true);
      setWebhookResult(null);
      try {
        const res = await ApiClient.triggerGitOpsWebhook(tenantId, repoId, payload);
        setWebhookResult(res);
        if (res.success) {
          toast({ type: 'success', title: 'GitOps Webhook Synced', description: res.message });
          await fetchDeployments();
        } else {
          toast({
            type: 'error',
            title: 'GitOps Webhook Blocked',
            description: res.errors.join('; ') || res.message,
          });
        }
        return res;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Webhook Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setWebhookTesting(false);
      }
    },
    [toast, fetchDeployments]
  );

  return {
    deployments,
    tenantRepos,
    loading,
    actionLoading,
    gitSyncing,
    gitSyncReport,
    webhookTesting,
    webhookResult,
    refresh: () => {
      fetchDeployments();
      fetchTenantRepos();
    },
    syncFromGit,
    promoteToProd,
    rebaseDev,
    setCanaryTraffic,
    rollbackAgent,
    registerTenantRepo,
    triggerWebhook,
  };
}
