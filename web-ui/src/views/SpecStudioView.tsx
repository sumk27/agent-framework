import React, { useState, useEffect } from 'react';
import {
  FileCode,
  Copy,
  Check,
  Send,
  Lock,
  Cpu,
  Layers,
  ShieldCheck,
  CheckCircle2,
  GitBranch,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { useToast } from '../components/Toast';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

interface SpecStudioViewProps {
  agent: AgentDefinition;
  currentUser: UserProfile;
}

export const SpecStudioView: React.FC<SpecStudioViewProps> = ({
  agent,
  currentUser,
}) => {
  const { toast } = useToast();
  const [yamlContent, setYamlContent] = useState(agent.yamlContent);
  const [branch, setBranch] = useState(agent.environment === 'prod' ? 'main' : 'dev');
  const [deployLoading, setDeployLoading] = useState(false);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    setYamlContent(agent.yamlContent);
    setBranch(agent.environment === 'prod' ? 'main' : 'dev');
  }, [agent.id, agent.yamlContent, agent.environment]);

  const perm = getAgentPermission(currentUser, agent);
  const isEditable = perm.permission === 'EDIT';

  const handleCopyYaml = () => {
    navigator.clipboard.writeText(yamlContent);
    setCopied(true);
    toast({ type: 'info', title: 'Copied to Clipboard', description: 'Agent YAML spec copied.' });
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

  const lineCount = yamlContent.split('\n').length;

  return (
    <div className="space-y-4">
      {/* Retool-inspired Spec Studio Workspace */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        {/* Main Spec Editor Canvas (8 cols) */}
        <div className="lg:col-span-8 flex flex-col bg-zinc-900/60 border border-zinc-800/80 rounded-xl overflow-hidden shadow-xs">
          {/* Editor Header Bar */}
          <div className="bg-zinc-950 px-4 py-2.5 border-b border-zinc-800/80 flex items-center justify-between">
            <div className="flex items-center gap-2 text-xs font-mono text-zinc-300">
              <FileCode className="w-3.5 h-3.5 text-zinc-400" />
              <span className="font-medium text-zinc-200">agent.yaml</span>
              <span className="text-zinc-600">/</span>
              <span className="text-zinc-400">{agent.name}</span>
              {!isEditable && (
                <span className="text-[11px] text-amber-500/80 flex items-center gap-1 ml-2 font-sans">
                  <Lock className="w-3 h-3" />
                  <span>Read Only</span>
                </span>
              )}
            </div>

            <div className="flex items-center gap-2">
              <span className="text-[11px] font-mono text-zinc-500">{lineCount} lines</span>
              <button
                type="button"
                onClick={handleCopyYaml}
                className="p-1 rounded text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/80 transition"
                title="Copy YAML"
                aria-label="Copy YAML"
              >
                {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
              </button>
            </div>
          </div>

          {/* YAML Textarea Editor */}
          <div className="p-1 flex-1 bg-zinc-950">
            <textarea
              value={yamlContent}
              onChange={(e) => setYamlContent(e.target.value)}
              readOnly={!isEditable}
              rows={26}
              className={cn(
                'w-full font-mono text-xs p-3.5 rounded-lg border-0 focus:outline-none resize-none leading-relaxed transition bg-transparent',
                isEditable
                  ? 'text-zinc-200 placeholder-zinc-600 focus:ring-1 focus:ring-zinc-700'
                  : 'text-zinc-400 cursor-not-allowed select-text'
              )}
              spellCheck={false}
            />
          </div>

          {/* Editor Footer Status */}
          <div className="bg-zinc-950/80 border-t border-zinc-800/80 px-4 py-2 text-xs text-zinc-500 flex items-center justify-between font-mono">
            <span className="flex items-center gap-1.5 text-zinc-400">
              <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
              <span>Valid Declarative Spec v{agent.version}</span>
            </span>
            <span className="text-[11px] text-zinc-500">UTF-8 &bull; YAML 1.2</span>
          </div>
        </div>

        {/* Retool-inspired Spec Properties Inspector (4 cols) */}
        <div className="lg:col-span-4 space-y-4">
          {/* Branch & Dev Deploy Action Card */}
          <Card className="p-4 space-y-3">
            <div className="flex items-center justify-between pb-2 border-b border-zinc-800/60">
              <span className="text-xs font-medium text-zinc-200">Deploy Spec to Dev</span>
              <span className="text-[10px] font-mono text-zinc-500">GitOps Sandbox</span>
            </div>

            <div className="space-y-1.5">
              <label className="text-[11px] text-zinc-400 block">Target Branch</label>
              <div className="flex items-center gap-2 bg-zinc-950 border border-zinc-800 rounded-lg px-2.5 py-1.5">
                <GitBranch className="w-3.5 h-3.5 text-zinc-500" />
                <input
                  type="text"
                  value={branch}
                  onChange={(e) => setBranch(e.target.value)}
                  disabled={!isEditable}
                  className="bg-transparent text-xs text-zinc-200 font-mono w-full focus:outline-none disabled:text-zinc-500"
                />
              </div>
            </div>

            <Button
              variant="primary"
              size="sm"
              disabled={!isEditable}
              loading={deployLoading}
              icon={isEditable ? <Send className="w-3.5 h-3.5" /> : <Lock className="w-3.5 h-3.5" />}
              onClick={handleDeployToDev}
              className="w-full justify-center"
            >
              {deployLoading ? 'Deploying Spec...' : isEditable ? 'Deploy Spec to Dev' : 'Locked (Read Only)'}
            </Button>
          </Card>

          {/* Model Routing Inspector */}
          <Card className="p-4 space-y-2.5">
            <div className="flex items-center gap-1.5 text-xs font-medium text-zinc-200 pb-2 border-b border-zinc-800/60">
              <Cpu className="w-3.5 h-3.5 text-zinc-400" />
              <span>Model Class Routing</span>
            </div>
            <div className="space-y-1 text-xs">
              <div className="flex justify-between py-1 border-b border-zinc-900">
                <span className="text-zinc-500">Fast/Cheap:</span>
                <span className="font-mono text-zinc-200">{agent.modelClasses.fastCheap}</span>
              </div>
              <div className="flex justify-between py-1">
                <span className="text-zinc-500">Reasoning-Heavy:</span>
                <span className="font-mono text-zinc-200">{agent.modelClasses.reasoningHeavy}</span>
              </div>
            </div>
          </Card>

          {/* Bound Tools & MCPs Inspector */}
          <Card className="p-4 space-y-2.5">
            <div className="flex items-center justify-between pb-2 border-b border-zinc-800/60">
              <div className="flex items-center gap-1.5 text-xs font-medium text-zinc-200">
                <Layers className="w-3.5 h-3.5 text-zinc-400" />
                <span>Bound Tools &amp; MCPs</span>
              </div>
              <span className="text-[11px] font-mono text-zinc-500">{agent.tools.length} attached</span>
            </div>
            <div className="space-y-1 max-h-40 overflow-y-auto">
              {agent.tools.map((t) => (
                <div key={t} className="flex items-center justify-between text-xs py-1 font-mono text-zinc-300">
                  <span className="truncate">{t}</span>
                  <span className="text-[10px] text-zinc-500">active</span>
                </div>
              ))}
            </div>
          </Card>

          {/* Governance & Policy Card */}
          <Card className="p-4 space-y-2.5">
            <div className="flex items-center gap-1.5 text-xs font-medium text-zinc-200 pb-2 border-b border-zinc-800/60">
              <ShieldCheck className="w-3.5 h-3.5 text-zinc-400" />
              <span>Governance &amp; RBAC</span>
            </div>
            <div className="space-y-1 text-xs">
              <div className="flex justify-between py-1 border-b border-zinc-900">
                <span className="text-zinc-500">Owner Group:</span>
                <span className="font-medium text-zinc-200">{agent.ownerGroup}</span>
              </div>
              <div className="flex justify-between py-1 border-b border-zinc-900">
                <span className="text-zinc-500">Deploy Policy:</span>
                <span className="text-zinc-300">
                  {agent.requireApprovalToDeploy ? 'Approval Required' : 'Autonomous'}
                </span>
              </div>
              <div className="flex justify-between py-1">
                <span className="text-zinc-500">Your Access:</span>
                <span className={isEditable ? 'text-emerald-400' : 'text-amber-400'}>
                  {perm.permission}
                </span>
              </div>
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
};
