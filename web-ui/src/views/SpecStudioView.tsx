import React, { useState, useEffect, useCallback } from 'react';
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
  Terminal,
  ChevronUp,
  ChevronDown,
  Play,
  GitCompare,
  X,
  Zap,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { AgentDefinition, UserProfile, getAgentPermission } from '../api/agents';
import { ExecuteToolResponse, StepTestResponse, AgentSpecDiff } from '../api/types';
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

  // Retool-Style Bottom Console State
  const [consoleOpen, setConsoleOpen] = useState(false);
  const [consoleTab, setConsoleTab] = useState<'tool' | 'prompt' | 'step'>('tool');
  const [testToolName, setTestToolName] = useState(agent.tools[0] || 'calculate_vat');
  const [testToolArgs, setTestToolArgs] = useState('{\n  "amount": 100.0,\n  "countryCode": "DE"\n}');
  const [testPrompt, setTestPrompt] = useState('Calculate VAT for order #9021');
  const [testStepId, setTestStepId] = useState(agent.steps?.[0]?.id || 'step_1');
  const [testStepMockInputs, setTestStepMockInputs] = useState('{\n  "orderId": "ORD-1092"\n}');
  const [testLoading, setTestLoading] = useState(false);
  const [toolResult, setToolResult] = useState<ExecuteToolResponse | null>(null);
  const [promptResult, setPromptResult] = useState<string | null>(null);
  const [stepTestResult, setStepTestResult] = useState<StepTestResponse | null>(null);

  // Pre-Promotion Git Diff Modal State
  const [diffModalOpen, setDiffModalOpen] = useState(false);
  const [diffLoading, setDiffLoading] = useState(false);
  const [specDiff, setSpecDiff] = useState<AgentSpecDiff | null>(null);

  useEffect(() => {
    setYamlContent(agent.yamlContent);
    setBranch(agent.environment === 'prod' ? 'main' : 'dev');
    if (agent.steps?.[0]?.id) {
      setTestStepId(agent.steps[0].id);
    }
  }, [agent.id, agent.yamlContent, agent.environment, agent.steps]);

  const perm = getAgentPermission(currentUser, agent);
  const isEditable = perm.permission === 'EDIT';

  const handleCopyYaml = () => {
    navigator.clipboard.writeText(yamlContent);
    setCopied(true);
    toast({ type: 'info', title: 'Copied to Clipboard', description: 'Agent YAML spec copied.' });
    setTimeout(() => setCopied(false), 2000);
  };

  const handleOpenGitDiff = async () => {
    setDiffModalOpen(true);
    setDiffLoading(true);
    try {
      const diff = await ApiClient.getAgentDiff(agent.name, branch, 'main');
      setSpecDiff(diff);
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Git Diff Failed',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setDiffLoading(false);
    }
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

  const handleRunBottomTest = useCallback(async () => {
    setTestLoading(true);
    try {
      if (consoleTab === 'tool') {
        let parsedArgs: Record<string, unknown> = {};
        if (testToolArgs.trim()) {
          parsedArgs = JSON.parse(testToolArgs);
        }
        const res = await ApiClient.executeTool(agent.name, {
          toolName: testToolName,
          arguments: parsedArgs,
        });
        setToolResult(res);
        toast({
          type: res.status === 'DENIED' ? 'error' : res.status === 'WAITING_APPROVAL' ? 'info' : 'success',
          title: `Tool ${res.status}`,
          description: `Tool [${testToolName}] returned status: ${res.status}`,
        });
      } else if (consoleTab === 'prompt') {
        const res = await ApiClient.createChatCompletion({
          model: agent.name,
          messages: [{ role: 'user', content: testPrompt }],
        });
        setPromptResult(res.choices[0]?.message.content || 'Completed');
        toast({ type: 'success', title: 'Inference Complete', description: 'Agent responded.' });
      } else {
        let parsedInputs: Record<string, any> = {};
        if (testStepMockInputs.trim()) {
          parsedInputs = JSON.parse(testStepMockInputs);
        }
        const res = await ApiClient.testStep(agent.name, testStepId, {
          mockInputs: parsedInputs,
        });
        setStepTestResult(res);
        toast({
          type: res.success ? 'success' : 'error',
          title: res.success ? `Step [${testStepId}] Passed (${res.executionLatencyMs}ms)` : `Step [${testStepId}] Failed`,
          description: res.success ? `Used ${res.tokensUsed} tokens` : (res.error || 'Execution failed'),
        });
      }
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Execution Error',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setTestLoading(false);
    }
  }, [agent.name, consoleTab, testPrompt, testStepId, testStepMockInputs, testToolArgs, testToolName, toast]);

  // Global Keyboard Shortcuts (Cmd+J to toggle console, Cmd+Enter to run test)
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'j') {
        e.preventDefault();
        setConsoleOpen((prev) => !prev);
      }
      if ((e.metaKey || e.ctrlKey) && e.key === 'Enter' && consoleOpen) {
        e.preventDefault();
        handleRunBottomTest();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [consoleOpen, handleRunBottomTest]);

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
              rows={consoleOpen ? 18 : 25}
              className={cn(
                'w-full font-mono text-xs p-3.5 rounded-lg border-0 focus:outline-none resize-none leading-relaxed transition bg-transparent',
                isEditable
                  ? 'text-zinc-200 placeholder-zinc-600 focus:ring-1 focus:ring-zinc-700'
                  : 'text-zinc-400 cursor-not-allowed select-text'
              )}
              spellCheck={false}
            />
          </div>

          {/* Retool-Style Collapsible Bottom Query/Test Console */}
          <div className="border-t border-zinc-800/80 bg-zinc-950">
            {/* Console Bar / Trigger */}
            <div
              onClick={() => setConsoleOpen(!consoleOpen)}
              className="px-4 py-2 flex items-center justify-between cursor-pointer hover:bg-zinc-900/50 transition select-none text-xs border-b border-zinc-900"
            >
              <div className="flex items-center gap-2">
                <Terminal className="w-3.5 h-3.5 text-sky-400" />
                <span className="font-medium text-zinc-200">Test Console</span>
                <span className="text-[10px] text-zinc-500 font-mono bg-zinc-900 px-1.5 py-0.5 rounded border border-zinc-800">
                  ⌘J
                </span>
                <span className="text-zinc-600 text-[11px]">|</span>
                <span className="text-[11px] text-zinc-400 font-mono">
                  {consoleTab === 'tool' ? `Tool: ${testToolName}` : consoleTab === 'step' ? `Step: ${testStepId}` : 'Ad-Hoc Prompt'}
                </span>
              </div>

              <div className="flex items-center gap-2 text-zinc-400">
                <span className="text-[10px] text-zinc-500 hidden sm:inline">
                  {consoleOpen ? 'Collapse' : 'Expand to test without leaving editor'}
                </span>
                {consoleOpen ? <ChevronDown className="w-3.5 h-3.5" /> : <ChevronUp className="w-3.5 h-3.5" />}
              </div>
            </div>

            {/* Console Expanded Drawer */}
            {consoleOpen && (
              <div className="p-3.5 space-y-3 bg-zinc-950/95 animate-fade-in text-xs border-t border-zinc-800/50">
                {/* Console Controls */}
                <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2">
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => setConsoleTab('tool')}
                      className={cn(
                        'px-2.5 py-1 rounded text-xs font-medium transition',
                        consoleTab === 'tool' ? 'bg-zinc-800 text-zinc-100' : 'text-zinc-400 hover:text-zinc-200'
                      )}
                    >
                      Tool Sandbox
                    </button>
                    <button
                      type="button"
                      onClick={() => setConsoleTab('prompt')}
                      className={cn(
                        'px-2.5 py-1 rounded text-xs font-medium transition',
                        consoleTab === 'prompt' ? 'bg-zinc-800 text-zinc-100' : 'text-zinc-400 hover:text-zinc-200'
                      )}
                    >
                      Prompt Test
                    </button>
                    <button
                      type="button"
                      onClick={() => setConsoleTab('step')}
                      className={cn(
                        'px-2.5 py-1 rounded text-xs font-medium transition flex items-center gap-1',
                        consoleTab === 'step' ? 'bg-zinc-800 text-zinc-100' : 'text-zinc-400 hover:text-zinc-200'
                      )}
                    >
                      <Zap className="w-3 h-3 text-amber-400" />
                      Step Canvas REPL
                    </button>
                  </div>

                  <div className="flex items-center gap-2">
                    <Button
                      variant="primary"
                      size="sm"
                      loading={testLoading}
                      disabled={testLoading}
                      onClick={handleRunBottomTest}
                      icon={<Play className="w-3 h-3 text-emerald-400" />}
                    >
                      Run (⌘Enter)
                    </Button>
                  </div>
                </div>

                {/* Console Main Testing Layout */}
                <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                  {/* Left: Input Payload */}
                  <div className="space-y-1.5">
                    {consoleTab === 'tool' ? (
                      <>
                        <div className="flex items-center justify-between">
                          <label className="text-[11px] text-zinc-400">Select Tool:</label>
                          <select
                            value={testToolName}
                            onChange={(e) => {
                              const val = e.target.value;
                              setTestToolName(val);
                              if (val.includes('vat')) setTestToolArgs('{\n  "amount": 100.0,\n  "countryCode": "DE"\n}');
                              else if (val.includes('refund')) setTestToolArgs('{\n  "orderId": "ORD-9912",\n  "amount": 49.99\n}');
                              else setTestToolArgs('{}');
                            }}
                            className="bg-zinc-900 border border-zinc-800 rounded px-2 py-0.5 text-xs text-zinc-200 font-mono focus:outline-none"
                          >
                            {agent.tools.map((t) => (
                              <option key={t} value={t}>
                                {t}
                              </option>
                            ))}
                          </select>
                        </div>
                        <textarea
                          value={testToolArgs}
                          onChange={(e) => setTestToolArgs(e.target.value)}
                          rows={4}
                          className="w-full bg-zinc-900 border border-zinc-800 rounded-lg p-2 font-mono text-xs text-zinc-200 focus:outline-none resize-none"
                          spellCheck={false}
                        />
                      </>
                    ) : consoleTab === 'prompt' ? (
                      <>
                        <label className="text-[11px] text-zinc-400 block">Test Prompt:</label>
                        <textarea
                          value={testPrompt}
                          onChange={(e) => setTestPrompt(e.target.value)}
                          rows={4}
                          className="w-full bg-zinc-900 border border-zinc-800 rounded-lg p-2 font-mono text-xs text-zinc-200 focus:outline-none resize-none"
                          placeholder="Type test prompt..."
                        />
                      </>
                    ) : (
                      <>
                        <div className="flex items-center justify-between">
                          <label className="text-[11px] text-zinc-400">Target DAG Step:</label>
                          <select
                            value={testStepId}
                            onChange={(e) => setTestStepId(e.target.value)}
                            className="bg-zinc-900 border border-zinc-800 rounded px-2 py-0.5 text-xs text-zinc-200 font-mono focus:outline-none"
                          >
                            {agent.steps && agent.steps.length > 0 ? (
                              agent.steps.map((s) => (
                                <option key={s.id} value={s.id}>
                                  {s.id} ({s.modelClass || 'DIRECT_TOOL'})
                                </option>
                              ))
                            ) : (
                              <option value="step_1">step_1</option>
                            )}
                          </select>
                        </div>
                        <textarea
                          value={testStepMockInputs}
                          onChange={(e) => setTestStepMockInputs(e.target.value)}
                          rows={4}
                          className="w-full bg-zinc-900 border border-zinc-800 rounded-lg p-2 font-mono text-xs text-zinc-200 focus:outline-none resize-none"
                          spellCheck={false}
                        />
                      </>
                    )}
                  </div>

                  {/* Right: Output Result Inspector */}
                  <div className="space-y-1 bg-zinc-900/60 p-2.5 rounded-lg border border-zinc-800/80">
                    <span className="text-[11px] text-zinc-500 block">Response Output:</span>
                    <div className="max-h-24 overflow-y-auto font-mono text-[11px] text-zinc-300">
                      {consoleTab === 'tool' ? (
                        toolResult ? (
                          <pre>{typeof toolResult.output === 'object' ? JSON.stringify(toolResult.output, null, 2) : String(toolResult.output)}</pre>
                        ) : (
                          <span className="text-zinc-600 italic">Press Run or ⌘Enter to execute tool payload.</span>
                        )
                      ) : consoleTab === 'prompt' ? (
                        promptResult ? (
                          <p>{promptResult}</p>
                        ) : (
                          <span className="text-zinc-600 italic">Press Run or ⌘Enter to test prompt completion.</span>
                        )
                      ) : stepTestResult ? (
                        <div className="space-y-1.5">
                          <div className="flex items-center gap-2 text-[10px]">
                            <span className={cn('px-1.5 py-0.5 rounded font-semibold', stepTestResult.success ? 'bg-emerald-950 text-emerald-400 border border-emerald-800' : 'bg-rose-950 text-rose-400 border border-rose-800')}>
                              {stepTestResult.success ? 'PASSED' : 'FAILED'}
                            </span>
                            <span className="text-zinc-400 font-mono">{stepTestResult.executionLatencyMs}ms</span>
                            <span className="text-zinc-500">&bull;</span>
                            <span className="text-zinc-400 font-mono">{stepTestResult.tokensUsed} tokens</span>
                          </div>
                          {stepTestResult.requestedToolName && (
                            <div className="text-[10px] text-amber-300 font-mono">
                              Requested Tool: {stepTestResult.requestedToolName}
                            </div>
                          )}
                          <pre className="whitespace-pre-wrap">{stepTestResult.outputContent || (stepTestResult.error ? `Error: ${stepTestResult.error}` : 'Step completed without text')}</pre>
                        </div>
                      ) : (
                        <span className="text-zinc-600 italic">Press Run or ⌘Enter to test step in isolated canvas.</span>
                      )}
                    </div>
                  </div>
                </div>
              </div>
            )}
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

            <div className="pt-2 border-t border-zinc-800/60">
              <Button
                variant="secondary"
                size="sm"
                icon={<GitCompare className="w-3.5 h-3.5 text-sky-400" />}
                onClick={handleOpenGitDiff}
                className="w-full justify-center text-xs"
              >
                View Pre-Promotion Git Diff
              </Button>
            </div>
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

      {/* Retool-inspired Pre-Promotion Visual Git Diff Modal */}
      {diffModalOpen && (
        <div className="fixed inset-0 z-50 bg-black/75 backdrop-blur-xs flex items-center justify-center p-4">
          <div className="bg-zinc-900 border border-zinc-800 rounded-xl max-w-3xl w-full max-h-[85vh] flex flex-col shadow-2xl overflow-hidden">
            {/* Modal Header */}
            <div className="px-5 py-3.5 border-b border-zinc-800 flex items-center justify-between bg-zinc-950">
              <div className="flex items-center gap-2">
                <GitCompare className="w-4 h-4 text-sky-400" />
                <h3 className="text-sm font-semibold text-zinc-100">
                  Pre-Promotion Git Spec Diff: <span className="font-mono text-zinc-300">{agent.name}</span>
                </h3>
              </div>
              <button
                type="button"
                onClick={() => setDiffModalOpen(false)}
                className="text-zinc-400 hover:text-zinc-200 transition"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* Modal Content */}
            <div className="p-5 overflow-y-auto space-y-4">
              {diffLoading ? (
                <div className="py-12 flex flex-col items-center justify-center text-zinc-400 text-xs gap-2">
                  <div className="w-5 h-5 border-2 border-sky-400 border-t-transparent rounded-full animate-spin" />
                  <span>Comparing dev branch against production baseline...</span>
                </div>
              ) : specDiff ? (
                <div className="space-y-3">
                  {/* Diff Summary Badges */}
                  <div className="flex flex-wrap items-center justify-between gap-2 bg-zinc-950 p-3 rounded-lg border border-zinc-800/80 text-xs">
                    <div className="flex items-center gap-2 font-mono text-zinc-300">
                      <span className="text-sky-400">[{specDiff.sourceBranch}: v{specDiff.sourceVersion}]</span>
                      <span>&rarr;</span>
                      <span className="text-emerald-400">[{specDiff.targetBranch}: v{specDiff.targetVersion}]</span>
                    </div>

                    <div className="flex items-center gap-2 font-mono text-[11px]">
                      <span className="px-2 py-0.5 rounded bg-emerald-950/80 border border-emerald-800/60 text-emerald-300">
                        +{specDiff.summary.stepsAdded} steps added
                      </span>
                      <span className="px-2 py-0.5 rounded bg-rose-950/80 border border-rose-800/60 text-rose-300">
                        -{specDiff.summary.stepsRemoved} removed
                      </span>
                      <span className="px-2 py-0.5 rounded bg-amber-950/80 border border-amber-800/60 text-amber-300">
                        ~{specDiff.summary.stepsModified} modified
                      </span>
                    </div>
                  </div>

                  {/* Unified Diff Lines */}
                  <div className="bg-zinc-950 rounded-lg border border-zinc-800 font-mono text-xs overflow-x-auto max-h-[420px] p-3 space-y-0.5">
                    {specDiff.diffLines.map((line, idx) => (
                      <div
                        key={idx}
                        className={cn(
                          'px-1.5 py-0.5 rounded whitespace-pre',
                          line.startsWith('+ ')
                            ? 'text-emerald-400 bg-emerald-950/30'
                            : line.startsWith('- ')
                            ? 'text-rose-400 bg-rose-950/30'
                            : 'text-zinc-400'
                        )}
                      >
                        {line}
                      </div>
                    ))}
                  </div>
                </div>
              ) : (
                <div className="text-zinc-500 text-xs">No diff available.</div>
              )}
            </div>

            {/* Modal Footer */}
            <div className="px-5 py-3 border-t border-zinc-800 flex justify-end bg-zinc-950">
              <Button variant="secondary" size="sm" onClick={() => setDiffModalOpen(false)}>
                Close
              </Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
