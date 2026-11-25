import React, { useState } from 'react';
import {
  GitPullRequest,
  CheckCircle2,
  RefreshCw,
  Sliders,
  ShieldCheck,
  Check,
  Sparkles,
  Lock,
  RotateCcw,
  UserCheck,
  Clock,
  AlertTriangle,
  ChevronDown,
  ChevronUp,
} from 'lucide-react';
import { DeploymentsResponse, GitSyncReport, PromotionRequest } from '../../api/types';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';

interface PipelineTabProps {
  deployments: DeploymentsResponse | null;
  gitSyncReport: GitSyncReport | null;
  gitSyncing: boolean;
  actionLoading: boolean;
  branches?: string[];
  pendingPromotions?: PromotionRequest[];
  onSyncFromGit: (branch: string, env: string) => Promise<unknown>;
  onPromote: (branch: string) => Promise<unknown>;
  onApprovePromotion?: (requestId: string, comment?: string) => Promise<unknown>;
  onRejectPromotion?: (requestId: string, reason?: string) => Promise<unknown>;
  onRebase: (branch: string) => Promise<unknown>;
  onCanaryCommit: (weight: number) => Promise<void>;
  onRollback: (version: string) => Promise<unknown>;
}

export const PipelineTab: React.FC<PipelineTabProps> = ({
  deployments,
  gitSyncReport,
  gitSyncing,
  actionLoading,
  branches = ['main', 'dev'],
  pendingPromotions = [],
  onSyncFromGit,
  onPromote,
  onApprovePromotion,
  onRejectPromotion,
  onRebase,
  onCanaryCommit,
  onRollback,
}) => {
  const [branch, setBranch] = useState('main');
  const [syncBranch, setSyncBranch] = useState<'main' | 'dev'>('main');
  const [canaryPercentage, setCanaryPercentage] = useState(10);
  const [rollbackTargetVersion, setRollbackTargetVersion] = useState('');
  const [expandedDiffId, setExpandedDiffId] = useState<string | null>(null);
  const [checkerComment, setCheckerComment] = useState('');

  return (
    <div className="space-y-6">
      {/* Git-First In-Memory/Redis Ingestion & Branch Status */}
      <div className="bg-slate-900/90 border border-emerald-500/20 p-4 rounded-2xl flex flex-col md:flex-row md:items-center justify-between gap-4 shadow-sm bg-gradient-to-r from-slate-900 via-slate-900 to-emerald-950/20">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-xl bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center shrink-0">
            <Sparkles className="w-5 h-5 text-emerald-400" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h4 className="text-sm font-bold text-white">Git-First In-Memory & Redis Cache</h4>
              <Badge variant="success" size="xs">
                Live Cache
              </Badge>
            </div>
            <p className="text-xs text-slate-400 mt-0.5">
              Agent YAML definitions sit in Git; primed into in-memory/Redis caches for instant zero-latency queries.
            </p>
            {gitSyncReport && (
              <div className="flex items-center gap-2 mt-2 text-[11px] font-mono text-emerald-300">
                <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
                <span>
                  Loaded {gitSyncReport.agentsLoaded} agents from branch{' '}
                  <span className="font-bold text-white">{gitSyncReport.branch}</span> ({gitSyncReport.environment?.toUpperCase()})
                </span>
              </div>
            )}
          </div>
        </div>

        <div className="flex items-center gap-2 self-start md:self-center">
          <div className="flex bg-slate-950 p-1 rounded-xl border border-slate-800 text-xs font-mono">
            <button
              type="button"
              onClick={() => setSyncBranch('main')}
              className={`px-2.5 py-1 rounded-lg transition-colors ${
                syncBranch === 'main'
                  ? 'bg-emerald-500/20 text-emerald-400 font-bold border border-emerald-500/30'
                  : 'text-slate-400 hover:text-white'
              }`}
            >
              main (Prod)
            </button>
            <button
              type="button"
              onClick={() => setSyncBranch('dev')}
              className={`px-2.5 py-1 rounded-lg transition-colors ${
                syncBranch === 'dev'
                  ? 'bg-blue-500/20 text-blue-400 font-bold border border-blue-500/30'
                  : 'text-slate-400 hover:text-white'
              }`}
            >
              dev (Dev)
            </button>
          </div>

          <Button
            variant="primary"
            size="sm"
            loading={gitSyncing}
            icon={!gitSyncing ? <RefreshCw className="w-3.5 h-3.5" /> : undefined}
            onClick={() => onSyncFromGit(syncBranch, syncBranch === 'main' ? 'prod' : 'dev')}
          >
            {gitSyncing ? 'Syncing...' : 'Sync Git to Cache'}
          </Button>
        </div>
      </div>

      {/* Visual Deployment Pipeline Graph */}
      <Card className="p-5 space-y-3">
        <h3 className="text-xs font-bold uppercase tracking-wider text-slate-400 flex items-center gap-2">
          <Sparkles className="w-4 h-4 text-emerald-400" /> GitOps Promotion Pipeline
        </h3>

        <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 relative">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[10px] font-mono text-blue-400 uppercase font-bold">Step 1 &bull; Dev</span>
              <span className="w-2 h-2 rounded-full bg-blue-400" />
            </div>
            <p className="text-xs font-bold text-white font-mono">Branch: {branch}</p>
            <p className="text-[11px] text-slate-400 mt-1">Speculative iteration & local sandbox tests.</p>
          </div>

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

          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 relative">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[10px] font-mono text-amber-400 uppercase font-bold">Step 3 &bull; Lock</span>
              <Lock className="w-4 h-4 text-amber-400" />
            </div>
            <p className="text-xs font-bold text-white">First-to-Prod CAS</p>
            <p className="text-[11px] text-slate-400 mt-1">Prevents stale branch overwrites.</p>
          </div>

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
      </Card>

      {/* Maker-Checker Sign-off Queue */}
      {pendingPromotions.length > 0 && (
        <Card className="p-5 border-amber-500/30 bg-amber-950/10 space-y-4">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <UserCheck className="w-4 h-4 text-amber-400" />
              <h3 className="text-xs font-bold uppercase tracking-wider text-amber-300">
                Maker-Checker Sign-Off Queue ({pendingPromotions.length} Pending)
              </h3>
            </div>
            <Badge variant="warning" size="xs">
              Four-Eyes Gate Active
            </Badge>
          </div>

          <p className="text-xs text-slate-300">
            Promotion to Production requested. Sign-off requires independent review by a Code Owner or Platform Admin (Maker cannot self-approve).
          </p>

          <div className="space-y-3">
            {pendingPromotions.map((p) => {
              const isDiffOpen = expandedDiffId === p.id;
              return (
                <div
                  key={p.id}
                  className="bg-slate-950 p-4 rounded-xl border border-slate-800 space-y-3 font-mono text-xs"
                >
                  <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 border-b border-slate-800 pb-2">
                    <div className="flex items-center gap-2">
                      <span className="text-amber-400 font-bold">{p.id}</span>
                      <span className="text-slate-400">&bull;</span>
                      <span className="text-white">
                        Branch: <strong className="text-emerald-400">{p.candidateBranch}</strong> (v{p.candidateVersion})
                      </span>
                    </div>
                    <div className="flex items-center gap-2 text-slate-400 text-[11px]">
                      <Clock className="w-3 h-3 text-slate-500" />
                      <span>{new Date(p.requestedAt).toLocaleTimeString()}</span>
                    </div>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-3 gap-2 text-slate-400 text-[11px]">
                    <div>
                      <span className="text-slate-500">Maker: </span>
                      <span className="text-slate-200">{p.makerId}</span>
                    </div>
                    <div>
                      <span className="text-slate-500">Maker Groups: </span>
                      <span className="text-slate-200">{p.makerGroups?.join(', ') || 'none'}</span>
                    </div>
                    <div>
                      <span className="text-slate-500">Required Sign-off: </span>
                      <span className="text-amber-400 font-medium">Code Owner or Admin</span>
                    </div>
                  </div>

                  {p.specDiff && (
                    <div>
                      <button
                        type="button"
                        onClick={() => setExpandedDiffId(isDiffOpen ? null : p.id)}
                        className="flex items-center gap-1.5 text-xs text-blue-400 hover:text-blue-300 transition"
                      >
                        {isDiffOpen ? <ChevronUp className="w-3.5 h-3.5" /> : <ChevronDown className="w-3.5 h-3.5" />}
                        {isDiffOpen ? 'Hide Spec Diff' : 'View Proposed Spec Diff'}
                      </button>

                      {isDiffOpen && (
                        <div className="mt-2 bg-slate-900/90 p-3 rounded-lg border border-slate-800 max-h-48 overflow-y-auto text-[11px] leading-relaxed">
                          {p.specDiff.split('\n').map((line, idx) => (
                            <div
                              key={idx}
                              className={
                                line.startsWith('+')
                                  ? 'text-emerald-400 bg-emerald-950/30 px-1 rounded'
                                  : line.startsWith('-')
                                  ? 'text-rose-400 bg-rose-950/30 px-1 rounded'
                                  : 'text-slate-400'
                              }
                            >
                              {line}
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  )}

                  {onApprovePromotion && (
                    <div className="flex flex-col sm:flex-row items-center gap-2 pt-2 border-t border-slate-800/80">
                      <input
                        type="text"
                        placeholder="Optional approval/rejection note..."
                        value={checkerComment}
                        onChange={(e) => setCheckerComment(e.target.value)}
                        className="flex-1 bg-slate-900 border border-slate-800 px-3 py-1.5 rounded-lg text-white text-xs focus:outline-none focus:border-slate-700"
                      />
                      <div className="flex items-center gap-2 w-full sm:w-auto">
                        <Button
                          variant="primary"
                          size="sm"
                          disabled={actionLoading}
                          icon={<CheckCircle2 className="w-3.5 h-3.5" />}
                          onClick={() => onApprovePromotion(p.id, checkerComment)}
                          className="flex-1 sm:flex-none"
                        >
                          Approve Sign-Off
                        </Button>
                        {onRejectPromotion && (
                          <Button
                            variant="secondary"
                            size="sm"
                            disabled={actionLoading}
                            onClick={() => onRejectPromotion(p.id, checkerComment || 'Rejected by reviewer')}
                            className="flex-1 sm:flex-none text-rose-400 hover:text-rose-300"
                          >
                            Reject
                          </Button>
                        )}
                      </div>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </Card>
      )}

      {/* Grid: Dev vs Prod Boards */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {/* Dev Environment Board */}
        <Card className="p-6 space-y-5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="w-2.5 h-2.5 rounded-full bg-blue-400 animate-pulse" />
              <h3 className="font-bold text-white text-base">Development Workspace (Dev)</h3>
            </div>
            <Badge variant="info" size="xs">
              Retool Branch Isolation
            </Badge>
          </div>

          <p className="text-xs text-slate-400 leading-relaxed">
            Engineers develop tools concurrently in isolated feature branches. Candidate specs are promoted to Prod after passing verification gates.
          </p>

          <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 space-y-3 font-mono text-xs">
            <div className="flex items-center justify-between">
              <span className="text-slate-500">Candidate Branch:</span>
              <div className="flex items-center gap-1.5">
                <input
                  type="text"
                  list="candidate-branches-list"
                  value={branch}
                  onChange={(e) => setBranch(e.target.value)}
                  className="bg-slate-900 border border-slate-800 px-2 py-1 rounded-lg text-white text-xs w-36 text-right focus:outline-none"
                  placeholder="e.g. dev/feature-a"
                />
                <datalist id="candidate-branches-list">
                  {branches.map((b) => (
                    <option key={b} value={b} />
                  ))}
                </datalist>
              </div>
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
            <Button
              variant="primary"
              size="md"
              disabled={actionLoading}
              icon={<GitPullRequest className="w-4 h-4" />}
              onClick={() => onPromote(branch)}
              className="flex-1"
            >
              Promote Candidate to Prod
            </Button>
            <Button
              variant="secondary"
              size="md"
              disabled={actionLoading}
              icon={<RefreshCw className="w-3.5 h-3.5" />}
              onClick={() => onRebase(branch)}
            >
              Rebase Dev
            </Button>
          </div>
        </Card>

        {/* Prod Environment Board */}
        <Card className="p-6 space-y-5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="w-2.5 h-2.5 rounded-full bg-emerald-400" />
              <h3 className="font-bold text-white text-base">Production Cluster (Prod)</h3>
            </div>
            <Badge variant="success" size="xs">
              First-to-Prod Locked
            </Badge>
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
              <Badge variant="success" size="xs">
                {canaryPercentage}% Canary
              </Badge>
            </div>
            <input
              type="range"
              min="0"
              max="100"
              step="5"
              value={canaryPercentage}
              onChange={(e) => setCanaryPercentage(Number(e.target.value))}
              onMouseUp={() => onCanaryCommit(canaryPercentage)}
              onTouchEnd={() => onCanaryCommit(canaryPercentage)}
              className="w-full accent-emerald-500 bg-slate-800 h-2 rounded-lg appearance-none cursor-pointer"
            />
            <div className="flex justify-between text-[10px] text-slate-500 mt-1 font-mono">
              <span>0% (Prod Safe)</span>
              <span>50% Split</span>
              <span>100% Full Cutover</span>
            </div>
          </div>

          {/* Emergency Production Rollback */}
          <div className="pt-3 border-t border-slate-800/80 space-y-2">
            <span className="text-xs text-slate-400 font-medium flex items-center gap-1.5">
              <RotateCcw className="w-3.5 h-3.5 text-rose-400" /> Emergency Production Rollback
            </span>
            <div className="flex items-center gap-2">
              <input
                type="text"
                placeholder="Rollback target version (e.g. 1.0.0)"
                value={rollbackTargetVersion}
                onChange={(e) => setRollbackTargetVersion(e.target.value)}
                className="flex-1 bg-slate-950 border border-slate-800 px-3 py-1.5 rounded-lg text-white text-xs font-mono focus:outline-none focus:border-rose-500/50"
              />
              <Button
                variant="danger"
                size="sm"
                disabled={actionLoading || !rollbackTargetVersion.trim()}
                icon={<RotateCcw className="w-3 h-3 text-rose-400" />}
                onClick={() => {
                  onRollback(rollbackTargetVersion);
                  setRollbackTargetVersion('');
                }}
              >
                Rollback
              </Button>
            </div>
          </div>
        </Card>
      </div>
    </div>
  );
};
