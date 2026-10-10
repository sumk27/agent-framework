import React, { useState, useEffect } from 'react';
import {
  Code2,
  Wrench,
  Send,
  CheckCircle2,
  Lock,
  Layers,
  Sparkles,
  ShieldAlert,
  Copy,
  Check,
  RotateCcw,
  Cpu,
  FileCode,
  ShieldCheck,
  ExternalLink,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { ExecuteToolResponse } from '../api/types';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { useToast } from '../components/Toast';

interface SpecStudioViewProps {
  agent: AgentDefinition;
  currentUser: UserProfile;
  onNavigateCatalog?: () => void;
}

export const SpecStudioView: React.FC<SpecStudioViewProps> = ({
  agent,
  currentUser,
  onNavigateCatalog,
}) => {
  const { toast } = useToast();
  const [yamlContent, setYamlContent] = useState(agent.yamlContent);
  const [branch, setBranch] = useState(agent.environment === 'prod' ? 'main' : 'dev');
  const [deployLoading, setDeployLoading] = useState(false);
  const [copied, setCopied] = useState(false);

  // Sync spec YAML when active agent changes
  useEffect(() => {
    setYamlContent(agent.yamlContent);
    setBranch(agent.environment === 'prod' ? 'main' : 'dev');
  }, [agent.id, agent.yamlContent, agent.environment]);

  // Compute permission for current user and agent
  const perm = getAgentPermission(currentUser, agent);
  const isEditable = perm.permission === 'EDIT';

  // Tool Sandbox State
  const [toolName, setToolName] = useState(agent.tools[0] || 'calculate_vat');
  const [toolArgs, setToolArgs] = useState('{\n  "amount": 100.0,\n  "countryCode": "DE"\n}');
  const [toolLoading, setToolLoading] = useState(false);
  const [toolResult, setToolResult] = useState<ExecuteToolResponse | null>(null);

  const handleCopyYaml = () => {
    navigator.clipboard.writeText(yamlContent);
    setCopied(true);
    toast({ type: 'info', title: 'Copied to Clipboard', description: 'Agent spec YAML copied.' });
    setTimeout(() => setCopied(false), 2000);
  };

  const handleDeployToDev = async () => {
    if (!isEditable) {
      toast({
        type: 'error',
        title: 'Action Denied',
        description: 'You do not have write permissions for this agent.',
      });
      return;
    }

    setDeployLoading(true);
    try {
      const res = await ApiClient.deployToDev(agent.name, branch, yamlContent);
      toast({
        type: 'success',
        title: 'Spec Deployed to Dev',
        description: `Version ${res.version} deployed to branch [${res.branch}].`,
      });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Deployment Failed',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setDeployLoading(false);
    }
  };

  const handleExecuteTool = async () => {
    setToolLoading(true);
    setToolResult(null);
    try {
      let parsedArgs: Record<string, unknown> = {};
      if (toolArgs.trim()) {
        parsedArgs = JSON.parse(toolArgs);
      }
      const res = await ApiClient.executeTool(agent.name, {
        toolName,
        arguments: parsedArgs,
      });
      setToolResult(res);
      toast({
        type: res.status === 'DENIED' ? 'error' : res.status === 'WAITING_APPROVAL' ? 'info' : 'success',
        title: `Tool ${res.status}`,
        description: `Tool [${toolName}] returned status ${res.status}.`,
      });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Tool Execution Error',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setToolLoading(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* Top Banner & Actions */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-2xl flex flex-col md:flex-row md:items-center justify-between gap-4 shadow-sm">
        <div>
          <div className="flex items-center gap-2">
            <h2 className="text-xl font-bold text-white flex items-center gap-2">
              <Code2 className="w-5 h-5 text-emerald-400" />
              Spec Studio &bull; {agent.name}
            </h2>
            <span className="text-xs px-2.5 py-0.5 rounded-full bg-slate-800 text-slate-300 font-mono">
              v{agent.version}
            </span>
          </div>
          <p className="text-xs text-slate-400 mt-1 max-w-2xl leading-relaxed">
            {agent.description}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <div className="flex items-center gap-1.5 bg-slate-950 border border-slate-800 px-3 py-1.5 rounded-xl text-xs">
            <span className="text-slate-400 font-mono">Branch:</span>
            <input
              type="text"
              value={branch}
              onChange={(e) => setBranch(e.target.value)}
              disabled={!isEditable}
              className="bg-transparent text-white font-mono text-xs w-16 focus:outline-none font-bold disabled:text-slate-500"
            />
          </div>

          <button
            onClick={handleDeployToDev}
            disabled={deployLoading || !isEditable}
            className={`flex items-center gap-2 font-semibold px-4 py-2 rounded-xl text-xs transition shadow-md ${
              isEditable
                ? 'bg-emerald-600 hover:bg-emerald-500 text-white shadow-emerald-950/30'
                : 'bg-slate-800 text-slate-500 cursor-not-allowed border border-slate-700/50'
            }`}
          >
            {isEditable ? <Send className="w-3.5 h-3.5" /> : <Lock className="w-3.5 h-3.5" />}
            {deployLoading ? 'Deploying...' : isEditable ? 'Deploy to Dev' : 'Read-Only (Locked)'}
          </button>
        </div>
      </div>

      {/* RBAC Access Notification Banner */}
      <div
        className={`p-4 rounded-2xl border text-xs flex items-center justify-between gap-3 shadow-sm ${
          isEditable
            ? 'bg-emerald-950/30 border-emerald-800/80 text-emerald-300'
            : 'bg-amber-950/30 border-amber-800/80 text-amber-300'
        }`}
      >
        <div className="flex items-center gap-2.5">
          {isEditable ? (
            <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
          ) : (
            <Lock className="w-4 h-4 text-amber-400 shrink-0" />
          )}
          <div>
            <span className="font-bold">
              {isEditable ? 'Edit Authorization Active' : 'Read-Only View Mode'}
            </span>
            <span className="text-slate-300 ml-2">
              User: <span className="font-mono text-white">{currentUser.name}</span> &bull; {perm.reason}
            </span>
          </div>
        </div>

        {onNavigateCatalog && (
          <button
            onClick={onNavigateCatalog}
            className="text-[11px] underline hover:text-white flex items-center gap-1 shrink-0 font-medium"
          >
            Change Agent in Catalog <ExternalLink className="w-3 h-3" />
          </button>
        )}
      </div>

      {/* Feature Highlights Pills */}
      <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
        <div className="bg-slate-900/60 border border-slate-800/80 p-3 rounded-xl flex items-center gap-3">
          <div className="w-8 h-8 rounded-lg bg-emerald-500/10 flex items-center justify-center text-emerald-400 shrink-0">
            <Cpu className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <p className="text-[11px] text-slate-400">Model Classes</p>
            <p className="text-xs font-bold text-slate-200 truncate">
              {agent.modelClasses.fastCheap} &bull; {agent.modelClasses.reasoningHeavy}
            </p>
          </div>
        </div>

        <div className="bg-slate-900/60 border border-slate-800/80 p-3 rounded-xl flex items-center gap-3">
          <div className="w-8 h-8 rounded-lg bg-blue-500/10 flex items-center justify-center text-blue-400 shrink-0">
            <Layers className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <p className="text-[11px] text-slate-400">Tools Available</p>
            <p className="text-xs font-bold text-slate-200">{agent.tools.length} configured</p>
          </div>
        </div>

        <div className="bg-slate-900/60 border border-slate-800/80 p-3 rounded-xl flex items-center gap-3">
          <div className="w-8 h-8 rounded-lg bg-amber-500/10 flex items-center justify-center text-amber-400 shrink-0">
            <Sparkles className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <p className="text-[11px] text-slate-400">Deploy Policy</p>
            <p className="text-xs font-bold text-slate-200">
              {agent.requireApprovalToDeploy ? 'Approval Required' : 'Autonomous'}
            </p>
          </div>
        </div>

        <div className="bg-slate-900/60 border border-slate-800/80 p-3 rounded-xl flex items-center gap-3">
          <div className="w-8 h-8 rounded-lg bg-purple-500/10 flex items-center justify-center text-purple-400 shrink-0">
            <ShieldCheck className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <p className="text-[11px] text-slate-400">Owner Group</p>
            <p className="text-xs font-bold text-emerald-400 truncate">{agent.ownerGroup}</p>
          </div>
        </div>
      </div>

      {/* Main Grid: YAML Editor vs Tool Sandbox */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* YAML Editor (7 cols) */}
        <div className="lg:col-span-7 bg-slate-900 border border-slate-800 rounded-2xl overflow-hidden flex flex-col shadow-sm">
          <div className="bg-slate-950/80 border-b border-slate-800 px-4 py-3 flex items-center justify-between">
            <div className="flex items-center gap-2 text-xs font-mono text-slate-300">
              <FileCode className="w-4 h-4 text-emerald-400" />
              <span>agent.yaml ({agent.name})</span>
              {!isEditable && (
                <span className="text-[10px] bg-amber-500/10 text-amber-400 border border-amber-500/20 px-2 py-0.5 rounded flex items-center gap-1">
                  <Lock className="w-2.5 h-2.5" /> Read-Only
                </span>
              )}
            </div>

            <div className="flex items-center gap-2">
              <button
                onClick={handleCopyYaml}
                className="p-1.5 text-slate-400 hover:text-white hover:bg-slate-800 rounded-lg transition"
                title="Copy YAML to clipboard"
              >
                {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
              </button>
            </div>
          </div>

          <div className="p-2 flex-1">
            <textarea
              value={yamlContent}
              onChange={(e) => setYamlContent(e.target.value)}
              readOnly={!isEditable}
              rows={24}
              className={`w-full font-mono text-xs p-4 rounded-xl border border-slate-800/80 focus:outline-none resize-none leading-relaxed transition ${
                isEditable
                  ? 'bg-slate-950 text-emerald-300 focus:border-emerald-500/50'
                  : 'bg-slate-950/60 text-slate-400 cursor-not-allowed select-text'
              }`}
              spellCheck={false}
            />
          </div>

          <div className="bg-slate-950/60 border-t border-slate-800/60 px-4 py-2.5 text-xs text-slate-400 flex items-center justify-between font-mono">
            <span className="flex items-center gap-1.5 text-emerald-400">
              <CheckCircle2 className="w-3.5 h-3.5" /> {isEditable ? 'Editable Spec' : 'Locked Spec (Read-Only)'}
            </span>
            <span>{yamlContent.split('\n').length} lines</span>
          </div>
        </div>

        {/* Tool Execution Sandbox (5 cols) */}
        <div className="lg:col-span-5 bg-slate-900 border border-slate-800 rounded-2xl overflow-hidden flex flex-col shadow-sm">
          <div className="bg-slate-950/80 border-b border-slate-800 px-4 py-3 flex items-center justify-between">
            <div className="flex items-center gap-2 text-xs font-bold text-white uppercase tracking-wider">
              <Wrench className="w-4 h-4 text-amber-400" />
              Tool Execution Sandbox
            </div>
            <span className="text-[11px] bg-amber-500/10 text-amber-400 border border-amber-500/20 px-2 py-0.5 rounded-full font-mono">
              Live Hooks
            </span>
          </div>

          <div className="p-4 space-y-4 flex-1">
            <div>
              <label className="block text-xs font-medium text-slate-400 mb-2">Select Configured Tool</label>
              <div className="grid grid-cols-2 gap-2">
                {agent.tools.slice(0, 4).map((t) => (
                  <button
                    key={t}
                    type="button"
                    onClick={() => {
                      setToolName(t);
                      if (t.includes('vat')) {
                        setToolArgs('{\n  "amount": 100.0,\n  "countryCode": "DE"\n}');
                      } else if (t.includes('refund')) {
                        setToolArgs('{\n  "orderId": "ORD-9912",\n  "amount": 49.99,\n  "reason": "customer return"\n}');
                      } else {
                        setToolArgs('{\n  "target": "cluster-default"\n}');
                      }
                    }}
                    className={`p-2.5 text-xs rounded-xl border text-left transition ${
                      toolName === t
                        ? 'bg-emerald-950/60 border-emerald-600 text-emerald-300'
                        : 'bg-slate-950 border-slate-800 text-slate-400 hover:border-slate-700'
                    }`}
                  >
                    <p className="font-bold font-mono truncate">{t}</p>
                    <p className="text-[10px] text-slate-500 mt-0.5">Click to test</p>
                  </button>
                ))}
              </div>
            </div>

            <div>
              <div className="flex items-center justify-between mb-1.5">
                <label className="text-xs font-medium text-slate-400">Arguments (JSON Payload)</label>
                <button
                  onClick={() => setToolArgs('{}')}
                  className="text-[10px] text-slate-500 hover:text-slate-300 font-mono flex items-center gap-1"
                >
                  <RotateCcw className="w-3 h-3" /> Clear
                </button>
              </div>
              <textarea
                value={toolArgs}
                onChange={(e) => setToolArgs(e.target.value)}
                rows={5}
                className="w-full bg-slate-950 text-amber-300 font-mono text-xs p-3 rounded-xl border border-slate-800 focus:border-amber-500/50 focus:outline-none"
              />
            </div>

            <button
              onClick={handleExecuteTool}
              disabled={toolLoading}
              className="w-full py-2.5 bg-amber-600 hover:bg-amber-500 disabled:opacity-50 text-white font-semibold rounded-xl text-xs transition flex items-center justify-center gap-2 shadow-md shadow-amber-950/30"
            >
              <Send className="w-3.5 h-3.5" />
              {toolLoading ? 'Executing via Python Worker...' : 'Execute Tool in Sandbox'}
            </button>

            {/* Output Panel */}
            {toolResult && (
              <div className="space-y-3 bg-slate-950 p-4 rounded-xl border border-slate-800 text-xs">
                <div className="flex items-center justify-between">
                  <span className="font-mono text-slate-300 font-semibold">{toolResult.toolName}</span>
                  <span
                    className={`px-2.5 py-0.5 rounded-full text-[10px] font-bold ${
                      toolResult.status === 'EXECUTED'
                        ? 'bg-emerald-500/20 text-emerald-400 border border-emerald-500/30'
                        : toolResult.status === 'WAITING_APPROVAL'
                        ? 'bg-amber-500/20 text-amber-400 border border-amber-500/30'
                        : 'bg-red-500/20 text-red-400 border border-red-500/30'
                    }`}
                  >
                    {toolResult.status}
                  </span>
                </div>

                <div>
                  <span className="text-slate-500 text-[11px] block mb-1">Result Payload:</span>
                  <pre className="p-3 rounded-lg bg-slate-900 text-emerald-300 font-mono text-[11px] overflow-x-auto border border-slate-800/80">
                    {typeof toolResult.output === 'object'
                      ? JSON.stringify(toolResult.output, null, 2)
                      : String(toolResult.output)}
                  </pre>
                </div>

                <div className="flex items-center justify-between text-[11px] pt-2 border-t border-slate-900">
                  <span className="text-slate-400 flex items-center gap-1.5">
                    <ShieldAlert className="w-3.5 h-3.5 text-emerald-400" />
                    Secrets Scrubbed:
                  </span>
                  <span className={toolResult.secretsRedacted ? 'text-amber-400 font-semibold' : 'text-slate-400 font-mono'}>
                    {toolResult.secretsRedacted ? 'Yes (Scrubbed)' : 'Clean'}
                  </span>
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};
