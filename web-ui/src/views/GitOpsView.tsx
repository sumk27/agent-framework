import React, { useState, useEffect } from 'react';
import {
  GitBranch,
  GitPullRequest,
  CheckCircle2,
  RefreshCw,
  Sliders,
  ShieldCheck,
  Check,
  Sparkles,
  Lock,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { DeploymentsResponse } from '../api/types';
import { useToast } from '../components/Toast';

interface GitOpsViewProps {
  agentName: string;
}

export const GitOpsView: React.FC<GitOpsViewProps> = ({ agentName }) => {
  const { toast } = useToast();
  const [deployments, setDeployments] = useState<DeploymentsResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [branch, setBranch] = useState('main');
  const [actionLoading, setActionLoading] = useState(false);
  const [canaryPercentage, setCanaryPercentage] = useState(10);

  const fetchDeployments = async () => {
    setLoading(true);
    try {
      const data = await ApiClient.getDeployments(agentName);
      setDeployments(data);
    } catch (err) {
      console.error('Failed to load deployments', err);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    fetchDeployments();
  }, [agentName]);

  const handlePromote = async () => {
    setActionLoading(true);
    try {
      const res = await ApiClient.promoteToProd(agentName, branch);
      toast({
        type: 'success',
        title: 'Promoted to Production',
        description: `Version ${res.version} is now active prodHead. First-to-prod lock acquired.`,
      });
      await fetchDeployments();
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Promotion Conflict or Gate Failure',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setActionLoading(false);
    }
  };

  const handleRebase = async () => {
    setActionLoading(true);
    try {
      const res = await ApiClient.rebaseDev(agentName, branch);
      toast({
        type: 'info',
        title: 'Dev Branch Rebased',
        description: `Branch ${res.branch} rebased onto prodHead (base: ${res.newBaseVersion || 'v1.0.0'}).`,
      });
      await fetchDeployments();
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Rebase Failed',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setActionLoading(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* Top Banner */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-2xl flex flex-col md:flex-row md:items-center justify-between gap-4 shadow-sm">
        <div>
          <h2 className="text-xl font-bold text-white flex items-center gap-2">
            <GitBranch className="w-5 h-5 text-emerald-400" />
            GitOps Lifecycle & Multi-Environment Control
          </h2>
          <p className="text-xs text-slate-400 mt-1 max-w-2xl">
            Single-cluster logical multi-tenancy (Dev vs. Prod) with First-to-Prod Concurrency Control, in-flight session pinning, and automated pre-deployment verification gates.
          </p>
        </div>

        <button
          onClick={fetchDeployments}
          disabled={loading}
          className="flex items-center gap-2 px-3.5 py-2 bg-slate-950 border border-slate-800 hover:border-slate-700 rounded-xl text-xs text-slate-300 font-mono transition"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin text-emerald-400' : ''}`} />
          Sync State
        </button>
      </div>

      {/* Visual Deployment Pipeline Graph */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-2xl space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-slate-400 flex items-center gap-2">
          <Sparkles className="w-4 h-4 text-emerald-400" /> GitOps Promotion Pipeline
        </h3>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
          {/* Step 1: Dev Branch */}
          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 relative">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[10px] font-mono text-blue-400 uppercase font-bold">Step 1 &bull; Dev</span>
              <span className="w-2 h-2 rounded-full bg-blue-400" />
            </div>
            <p className="text-xs font-bold text-white font-mono">Branch: {branch}</p>
            <p className="text-[11px] text-slate-400 mt-1">Speculative iteration & local sandbox tests.</p>
          </div>

          {/* Step 2: Verification Gate */}
          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 relative">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[10px] font-mono text-emerald-400 uppercase font-bold">Step 2 &bull; Gate</span>
              <ShieldCheck className="w-4 h-4 text-emerald-400" />
            </div>
            <p className="text-xs font-bold text-white">PreDeploy Verification</p>
            <p className="text-[11px] text-emerald-400 mt-1 flex items-center gap-1">
              <Check className="w-3 h-3" /> 3 automated tests passed
            </p>
          </div>

          {/* Step 3: First-to-Prod Lock */}
          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 relative">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[10px] font-mono text-amber-400 uppercase font-bold">Step 3 &bull; Lock</span>
              <Lock className="w-4 h-4 text-amber-400" />
            </div>
            <p className="text-xs font-bold text-white">First-to-Prod CAS</p>
            <p className="text-[11px] text-slate-400 mt-1">Prevents stale branch overwrites.</p>
          </div>

          {/* Step 4: Pinned Production */}
          <div className="bg-slate-950 p-4 rounded-xl border border-emerald-900/60 relative">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[10px] font-mono text-emerald-400 uppercase font-bold">Step 4 &bull; Prod</span>
              <CheckCircle2 className="w-4 h-4 text-emerald-400" />
            </div>
            <p className="text-xs font-bold text-white font-mono">
              Prod Head: {deployments?.prodHead?.version || 'v1.0.0'}
            </p>
            <p className="text-[11px] text-slate-400 mt-1">{canaryPercentage}% Canary Active</p>
          </div>
        </div>
      </div>

      {/* Grid: Dev vs Prod Boards */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {/* Dev Environment Board */}
        <div className="bg-slate-900 border border-slate-800 rounded-2xl p-6 space-y-5 shadow-sm">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="w-2.5 h-2.5 rounded-full bg-blue-400 animate-pulse" />
              <h3 className="font-bold text-white text-base">Development Workspace (Dev)</h3>
            </div>
            <span className="text-xs px-2.5 py-0.5 rounded-full bg-blue-500/10 text-blue-400 border border-blue-500/20 font-mono">
              Unpinned
            </span>
          </div>

          <p className="text-xs text-slate-400 leading-relaxed">
            Engineers develop tools concurrently. When ready, candidate specs are promoted to Prod after passing verification gates.
          </p>

          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 space-y-3 font-mono text-xs">
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Candidate Branch:</span>
              <input
                type="text"
                value={branch}
                onChange={(e) => setBranch(e.target.value)}
                className="bg-slate-900 border border-slate-800 px-2 py-1 rounded-lg text-white text-xs w-24 text-right focus:outline-none"
              />
            </div>
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Verification Gate:</span>
              <span className="text-emerald-400 font-semibold">Active (preDeployTests)</span>
            </div>
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Cost Ceiling:</span>
              <span className="text-slate-300">$0.050 / run cap</span>
            </div>
          </div>

          <div className="flex items-center gap-3 pt-1">
            <button
              onClick={handlePromote}
              disabled={actionLoading}
              className="flex-1 py-2.5 bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white font-semibold rounded-xl text-xs flex items-center justify-center gap-2 transition shadow-md shadow-emerald-950/30"
            >
              <GitPullRequest className="w-4 h-4" />
              Promote Candidate to Prod
            </button>
            <button
              onClick={handleRebase}
              disabled={actionLoading}
              className="py-2.5 px-4 bg-slate-800 hover:bg-slate-700 disabled:opacity-50 text-slate-200 font-semibold rounded-xl text-xs flex items-center justify-center gap-1.5 transition border border-slate-700"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              Rebase Dev
            </button>
          </div>
        </div>

        {/* Prod Environment Board */}
        <div className="bg-slate-900 border border-slate-800 rounded-2xl p-6 space-y-5 shadow-sm">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="w-2.5 h-2.5 rounded-full bg-emerald-400" />
              <h3 className="font-bold text-white text-base">Production Cluster (Prod)</h3>
            </div>
            <span className="text-xs px-2.5 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 font-mono">
              First-to-Prod Locked
            </span>
          </div>

          <p className="text-xs text-slate-400 leading-relaxed">
            Active production head. In-flight client sessions remain pinned to their starting version to prevent conversation disruption.
          </p>

          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 space-y-3 font-mono text-xs">
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Prod Head Version:</span>
              <span className="text-emerald-400 font-bold">
                {deployments?.prodHead?.version || '1.0.0'}
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Commit SHA:</span>
              <span className="text-slate-300">
                {deployments?.prodHead?.commitSha
                  ? deployments.prodHead.commitSha.substring(0, 8)
                  : 'c9f81a4b'}
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Last Deployed:</span>
              <span className="text-slate-400">
                {deployments?.prodHead?.deployedAt
                  ? new Date(deployments.prodHead.deployedAt).toLocaleString()
                  : 'Active'}
              </span>
            </div>
          </div>

          {/* Canary Slider */}
          <div className="pt-1">
            <div className="flex items-center justify-between text-xs mb-2">
              <span className="text-slate-400 flex items-center gap-1.5 font-medium">
                <Sliders className="w-3.5 h-3.5 text-emerald-400" /> Canary Traffic Routing
              </span>
              <span className="text-emerald-400 font-mono font-bold">{canaryPercentage}% Canary</span>
            </div>
            <input
              type="range"
              min="0"
              max="100"
              step="5"
              value={canaryPercentage}
              onChange={(e) => setCanaryPercentage(Number(e.target.value))}
              className="w-full accent-emerald-500 bg-slate-800 h-2 rounded-lg appearance-none cursor-pointer"
            />
            <div className="flex justify-between text-[10px] text-slate-500 mt-1 font-mono">
              <span>0% (Prod Safe)</span>
              <span>50% Split</span>
              <span>100% Full Cutover</span>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};
