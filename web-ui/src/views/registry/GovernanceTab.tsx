import React, { useState, useEffect } from 'react';
import {
  ShieldCheck,
  Lock,
  FolderTree,
  RefreshCw,
  CheckCircle2,
  XCircle,
} from 'lucide-react';
import { ResourceObjectDto } from '../../api/types';
import { useResourceGovernance } from '../../hooks/useResourceGovernance';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { cn } from '../../lib/utils';

const DEMO_RESOURCES: ResourceObjectDto[] = [
  {
    arn: 'arn:agentplatform:acme:mcp:def/stripe',
    type: 'MCP_DEF',
    name: 'stripe',
    acl: {
      primaryOwner: 'admin',
      ownerGroup: 'platform-engineering',
      groupRules: [],
      userRules: [],
      inheritParentAcl: false,
      explicitDenyActions: [],
    },
    spec: { description: 'Stripe Blueprint with tool schemas lookup_invoice and issue_refund' },
    tags: { tier: 'global' },
  },
  {
    arn: 'arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod',
    type: 'MCP_INSTANCE',
    name: 'stripe-prod',
    parentArn: 'arn:agentplatform:acme:mcp:def/stripe',
    acl: {
      primaryOwner: 'alice',
      ownerGroup: 'ecommerce',
      groupRules: [{ groupPath: 'ecommerce/**', allowedActions: ['tool:execute'], role: 'OPERATOR' }],
      userRules: [],
      inheritParentAcl: false,
      explicitDenyActions: [],
    },
    spec: { environment: 'prod', credentialKeyRef: 'stripe_prod_key', endpoint: 'https://mcp.internal/stripe' },
    tags: { env: 'prod', team: 'ecommerce' },
  },
  {
    arn: 'arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/lookup_invoice',
    type: 'MCP_TOOL',
    name: 'lookup_invoice',
    parentArn: 'arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod',
    acl: {
      primaryOwner: 'alice',
      ownerGroup: 'ecommerce',
      groupRules: [],
      userRules: [],
      inheritParentAcl: true,
      explicitDenyActions: [],
    },
    spec: { sensitive: false, description: 'Read customer invoices' },
    tags: { tool: 'read' },
  },
  {
    arn: 'arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/issue_refund',
    type: 'MCP_TOOL',
    name: 'issue_refund',
    parentArn: 'arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod',
    acl: {
      primaryOwner: 'alice',
      ownerGroup: 'ecommerce',
      groupRules: [],
      userRules: [],
      inheritParentAcl: true,
      explicitDenyActions: ['tool:unapproved_execute'],
    },
    spec: { sensitive: true, description: 'Execute financial refund' },
    tags: { tool: 'financial-write' },
  },
  {
    arn: 'arn:agentplatform:acme:vectordb:database/qdrant-prod/finance_kb',
    type: 'VECTOR_DB',
    name: 'finance_kb',
    parentArn: 'arn:agentplatform:acme:vectordb:cluster/qdrant-prod',
    acl: {
      primaryOwner: 'dan',
      ownerGroup: 'engineering/fintech',
      groupRules: [{ groupPath: 'engineering/fintech/**', allowedActions: ['vectordb:create_collection', 'vectordb:read', 'vectordb:write'], role: 'MEMBER' }],
      userRules: [],
      inheritParentAcl: true,
      explicitDenyActions: [],
    },
    spec: { retentionDays: 365, engine: 'QDRANT' },
    tags: { cluster: 'qdrant-prod' },
  },
  {
    arn: 'arn:agentplatform:acme:agent:dept/support/customer-support-agent',
    type: 'AGENT',
    name: 'customer-support-agent',
    acl: {
      primaryOwner: 'support-admin',
      ownerGroup: 'support-team',
      groupRules: [{ groupPath: 'support/**', allowedActions: ['agent:execute', 'agent:view'], role: 'MEMBER' }],
      userRules: [],
      inheritParentAcl: true,
      explicitDenyActions: ['agent:delete'],
    },
    spec: { version: '1.0.0', branch: 'main' },
    tags: { tier: 'prod' },
  },
];

export const GovernanceTab: React.FC = () => {
  const { resources, loadingResources, evalResult, evaluating, fetchResources, evaluateAuth } =
    useResourceGovernance();

  const [resourceFilter, setResourceFilter] = useState<string>('ALL');
  const [evalUserId, setEvalUserId] = useState('alice');
  const [evalGroup, setEvalGroup] = useState('engineering/fintech/billing');
  const [evalTargetArn, setEvalTargetArn] = useState(
    'arn:agentplatform:acme:mcp:instance/ecommerce/prod/stripe-prod/tool/lookup_invoice'
  );
  const [evalAction, setEvalAction] = useState('tool:execute');
  const [evalAgentArn, setEvalAgentArn] = useState('');

  useEffect(() => {
    fetchResources(DEMO_RESOURCES);
  }, [fetchResources]);

  const handleRunEvaluation = () => {
    const groups = evalGroup.split(',').map((g) => g.trim()).filter(Boolean);
    evaluateAuth({
      userId: evalUserId,
      groups,
      isSystemAdmin: evalUserId === 'admin',
      targetArn: evalTargetArn,
      action: evalAction,
      agentArn: evalAgentArn.trim() || undefined,
    });
  };

  return (
    <div className="space-y-6">
      {/* Header Banner */}
      <div className="bg-gradient-to-r from-blue-950/40 via-slate-900/60 to-purple-950/40 border border-blue-900/30 rounded-2xl p-6 flex flex-col md:flex-row items-start md:items-center justify-between gap-4">
        <div className="space-y-1.5">
          <div className="flex items-center gap-2">
            <span className="p-2 bg-blue-500/10 text-blue-400 rounded-lg border border-blue-500/20">
              <ShieldCheck className="w-5 h-5" />
            </span>
            <h2 className="text-base font-bold text-white font-mono">
              Universal Object-Level Resource Governance & Hierarchical RBAC
            </h2>
          </div>
          <p className="text-xs text-slate-400 max-w-2xl leading-relaxed">
            Every Agent, Step, MCP Definition, Team Instance, Tool, and Vector DB Collection is an immutable ResourceObject
            governed by canonical ARNs (<code className="text-blue-300 font-mono text-[11px]">arn:agentplatform:&lt;tenant&gt;:&lt;service&gt;:&lt;type&gt;/&lt;path&gt;</code>)
            with inherited sub-group expansion, team-isolated credentials, and Confused Deputy prevention.
          </p>
        </div>

        <Button
          variant="secondary"
          size="sm"
          loading={loadingResources}
          icon={!loadingResources ? <RefreshCw className="w-3.5 h-3.5 text-blue-400" /> : undefined}
          onClick={() => fetchResources(DEMO_RESOURCES)}
        >
          Refresh Registry
        </Button>
      </div>

      {/* Interactive Live PDP Evaluator */}
      <Card className="space-y-4">
        <div className="flex items-center justify-between border-b border-slate-800 pb-3">
          <div className="flex items-center gap-2">
            <Lock className="w-4 h-4 text-emerald-400" />
            <h3 className="text-sm font-semibold text-white">Live Policy Decision Point (PDP) Evaluator</h3>
          </div>
          <Badge variant="default" size="xs">
            AWS IAM Closed-By-Default + Explicit DENY Overrides
          </Badge>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-3">
          <div>
            <label className="text-[11px] font-mono text-slate-400 block mb-1">User ID</label>
            <input
              type="text"
              value={evalUserId}
              onChange={(e) => setEvalUserId(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-2.5 py-1.5 text-xs font-mono text-white focus:outline-none focus:border-blue-500"
            />
          </div>

          <div>
            <label className="text-[11px] font-mono text-slate-400 block mb-1">User Group Hierarchy</label>
            <input
              type="text"
              placeholder="e.g. engineering/fintech/billing"
              value={evalGroup}
              onChange={(e) => setEvalGroup(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-2.5 py-1.5 text-xs font-mono text-blue-300 focus:outline-none focus:border-blue-500"
            />
          </div>

          <div>
            <label className="text-[11px] font-mono text-slate-400 block mb-1">Requested Action</label>
            <input
              type="text"
              placeholder="e.g. tool:execute"
              value={evalAction}
              onChange={(e) => setEvalAction(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-2.5 py-1.5 text-xs font-mono text-emerald-300 focus:outline-none focus:border-blue-500"
            />
          </div>

          <div>
            <label className="text-[11px] font-mono text-slate-400 block mb-1">Delegated Agent ARN (Optional)</label>
            <input
              type="text"
              placeholder="arn:...:agent:dept/support/customer-bot"
              value={evalAgentArn}
              onChange={(e) => setEvalAgentArn(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-2.5 py-1.5 text-xs font-mono text-purple-300 focus:outline-none focus:border-blue-500"
            />
          </div>
        </div>

        <div>
          <label className="text-[11px] font-mono text-slate-400 block mb-1">Target Resource ARN</label>
          <div className="flex gap-2">
            <input
              type="text"
              value={evalTargetArn}
              onChange={(e) => setEvalTargetArn(e.target.value)}
              className="flex-1 bg-slate-950 border border-slate-800 rounded-lg px-3 py-1.5 text-xs font-mono text-amber-300 focus:outline-none focus:border-blue-500"
            />
            <Button
              variant="primary"
              size="sm"
              loading={evaluating}
              icon={!evaluating ? <ShieldCheck className="w-3.5 h-3.5" /> : undefined}
              onClick={handleRunEvaluation}
              className="bg-blue-600 hover:bg-blue-500 border-blue-500/30"
            >
              {evaluating ? 'Evaluating...' : 'Evaluate Authorization'}
            </Button>
          </div>
        </div>

        {/* Evaluation Result Display */}
        {evalResult && (
          <div
            className={cn(
              'p-3.5 rounded-xl border flex items-start justify-between gap-3 animate-fade-in',
              evalResult.allowed
                ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-300'
                : 'bg-rose-500/10 border-rose-500/30 text-rose-300'
            )}
          >
            <div className="flex items-start gap-2.5">
              {evalResult.allowed ? (
                <CheckCircle2 className="w-5 h-5 text-emerald-400 shrink-0 mt-0.5" />
              ) : (
                <XCircle className="w-5 h-5 text-rose-400 shrink-0 mt-0.5" />
              )}
              <div>
                <span className="font-bold text-xs font-mono uppercase tracking-wider block">
                  {evalResult.allowed ? 'AUTHORIZATION GRANTED' : 'AUTHORIZATION DENIED'}
                </span>
                <p className="text-xs mt-0.5 text-slate-200">{evalResult.reason}</p>
                {evalResult.matchedRule && (
                  <Badge variant="subtle" size="xs" className="mt-1.5">
                    Rule Matched: {evalResult.matchedRule}
                  </Badge>
                )}
              </div>
            </div>

            <div className="text-right text-[10px] font-mono text-slate-400 shrink-0">
              <span>Scope: {evalGroup}</span>
            </div>
          </div>
        )}
      </Card>

      {/* Universal Resource Catalog */}
      <div className="space-y-3">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <FolderTree className="w-4 h-4 text-blue-400" />
            <h3 className="text-sm font-semibold text-white">Universal Platform Resources</h3>
            <span className="text-xs text-slate-400">({resources.length} objects indexed)</span>
          </div>

          {/* Type Filter Pills */}
          <div className="flex items-center gap-1 overflow-x-auto pb-1 sm:pb-0">
            {['ALL', 'AGENT', 'MCP_DEF', 'MCP_INSTANCE', 'MCP_TOOL', 'VECTOR_DB'].map((t) => (
              <button
                key={t}
                onClick={() => setResourceFilter(t)}
                className={cn(
                  'px-2.5 py-1 text-[11px] font-mono rounded-lg transition-colors',
                  resourceFilter === t
                    ? 'bg-blue-600 text-white font-medium'
                    : 'bg-slate-900 hover:bg-slate-800 text-slate-400'
                )}
              >
                {t}
              </button>
            ))}
          </div>
        </div>

        {/* Resources Table */}
        <div className="bg-slate-900/60 border border-slate-800 rounded-xl overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-950/80 border-b border-slate-800 text-[11px] font-mono text-slate-400 uppercase">
                <tr>
                  <th className="py-2.5 px-4">Resource ARN</th>
                  <th className="py-2.5 px-3">Type</th>
                  <th className="py-2.5 px-3">Primary Owner / Group</th>
                  <th className="py-2.5 px-3">ACL Inheritance</th>
                  <th className="py-2.5 px-3">Explicit Denials</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800 font-mono">
                {resources
                  .filter((r) => resourceFilter === 'ALL' || r.type === resourceFilter)
                  .map((r) => {
                    const arnStr =
                      typeof r.arn === 'string'
                        ? r.arn
                        : `${r.arn.service}:${r.arn.resourceType}/${r.arn.resourcePath}`;
                    return (
                      <tr key={arnStr} className="hover:bg-slate-900/50 transition">
                        <td className="py-2.5 px-4 text-blue-300 font-semibold truncate max-w-xs">
                          {arnStr}
                        </td>
                        <td className="py-2.5 px-3">
                          <Badge
                            variant={
                              r.type.startsWith('MCP')
                                ? 'success'
                                : r.type.startsWith('VECTOR')
                                ? 'purple'
                                : 'warning'
                            }
                            size="xs"
                          >
                            {r.type}
                          </Badge>
                        </td>
                        <td className="py-2.5 px-3 text-slate-300">
                          <span className="text-white font-medium">{r.acl.primaryOwner}</span>
                          {r.acl.ownerGroup && (
                            <span className="text-slate-400 text-[11px] block">
                              grp: {r.acl.ownerGroup}
                            </span>
                          )}
                        </td>
                        <td className="py-2.5 px-3">
                          {r.acl.inheritParentAcl ? (
                            <span className="text-[10px] text-emerald-400 flex items-center gap-1">
                              <CheckCircle2 className="w-3 h-3" />
                              <span>Inherits Ancestor</span>
                            </span>
                          ) : (
                            <span className="text-[10px] text-slate-400 flex items-center gap-1">
                              <Lock className="w-3 h-3" />
                              <span>Root Boundary</span>
                            </span>
                          )}
                        </td>
                        <td className="py-2.5 px-3">
                          {r.acl.explicitDenyActions && r.acl.explicitDenyActions.length > 0 ? (
                            <div className="flex gap-1 flex-wrap">
                              {r.acl.explicitDenyActions.map((d) => (
                                <Badge key={d} variant="error" size="xs">
                                  {d}
                                </Badge>
                              ))}
                            </div>
                          ) : (
                            <span className="text-slate-600 text-[11px]">—</span>
                          )}
                        </td>
                      </tr>
                    );
                  })}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </div>
  );
};
