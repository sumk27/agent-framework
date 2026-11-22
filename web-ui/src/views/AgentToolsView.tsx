import React, { useState } from 'react';
import {
  Wrench,
  Server,
  Terminal,
  Play,
  CheckCircle2,
  AlertCircle,
  ShieldAlert,
  ShieldCheck,
  Plus,
  Save,
  Lock,
  Code2,
  Activity,
} from 'lucide-react';
import {
  AgentDefinition,
  UserProfile,
  GLOBAL_MCP_SERVERS,
  syncAgentYamlFromVisual,
} from '../api/agents';
import { MCPDefinition, PythonWorkerToolDef } from '../api/types';
import { useToast } from '../components/Toast';
import { useToolSandbox } from '../hooks/useToolSandbox';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Modal } from '../components/ui/Modal';
import { cn } from '../lib/utils';

interface AgentToolsViewProps {
  agent: AgentDefinition;
  currentUser: UserProfile;
  isEditable: boolean;
  onUpdateAgent: (updated: AgentDefinition) => void;
}

export const AgentToolsView: React.FC<AgentToolsViewProps> = ({
  agent,
  currentUser: _currentUser,
  isEditable,
  onUpdateAgent,
}) => {
  const { toast } = useToast();
  const [mcpServers, setMcpServers] = useState<MCPDefinition[]>(agent.mcpServers || []);
  const [customTools, setCustomTools] = useState<PythonWorkerToolDef[]>(agent.customTools || []);

  const {
    probingMcp,
    mcpProbeResults,
    probeMcpHealth,
    runningSandbox,
    sandboxResult,
    executeSandboxTool,
  } = useToolSandbox();

  // Selected tool for sandbox
  const [selectedToolForSandbox, setSelectedToolForSandbox] = useState<PythonWorkerToolDef>(
    customTools[0] || {
      name: 'calculate_vat',
      type: 'entrypoint',
      entrypoint: 'tools/refund.py:calculate_vat',
      description: 'Calculates European VAT based on country code',
      requireApproval: false,
      timeoutSeconds: 15,
      sampleArguments: '{\n  "amount": 100.0,\n  "countryCode": "DE"\n}',
    }
  );
  const [sandboxArgs, setSandboxArgs] = useState(
    selectedToolForSandbox.sampleArguments || '{\n  "query": "test"\n}'
  );

  // Modal states
  const [showAddToolModal, setShowAddToolModal] = useState(false);
  const [newToolName, setNewToolName] = useState('');
  const [newToolDesc, setNewToolDesc] = useState('');
  const [newToolType, setNewToolType] = useState<'inline' | 'entrypoint'>('inline');
  const [newToolCode, setNewToolCode] = useState(
    `def run(args: dict) -> dict:\n    # Enter custom Python tool logic\n    return {"status": "SUCCESS", "result": args}`
  );
  const [newToolRequireApproval, setNewToolRequireApproval] = useState(false);

  const [showAddMcpModal, setShowAddMcpModal] = useState(false);
  const [selectedGlobalMcp, setSelectedGlobalMcp] = useState<string>(GLOBAL_MCP_SERVERS[1]?.name || '');

  // Save changes and sync YAML
  const handleSaveToolsConfig = () => {
    if (!isEditable) {
      toast({ type: 'error', title: 'Permission Denied', description: 'Read-only access.' });
      return;
    }
    const allToolNames = [
      ...customTools.map((t) => t.name),
      ...mcpServers.map((m) => m.name),
    ];
    const updatedAgent: AgentDefinition = {
      ...agent,
      mcpServers,
      customTools,
      tools: allToolNames,
    };
    updatedAgent.yamlContent = syncAgentYamlFromVisual(updatedAgent);
    onUpdateAgent(updatedAgent);
    toast({
      type: 'success',
      title: 'Tools & MCPs Saved',
      description: 'Specification synchronized with active tools and MCP servers.',
    });
  };

  // Add Custom Python Tool
  const handleCreateCustomTool = () => {
    if (!newToolName.trim()) {
      toast({ type: 'error', title: 'Name Required', description: 'Please enter a tool name.' });
      return;
    }
    const toolDef: PythonWorkerToolDef = {
      name: newToolName.trim(),
      type: newToolType,
      description: newToolDesc,
      inlineCode: newToolType === 'inline' ? newToolCode : undefined,
      entrypoint: newToolType === 'entrypoint' ? `tools/${newToolName}.py:run` : undefined,
      requireApproval: newToolRequireApproval,
      timeoutSeconds: 20,
      sampleArguments: '{\n  "query": "sample"\n}',
    };
    setCustomTools((prev) => [...prev, toolDef]);
    setShowAddToolModal(false);
    setNewToolName('');
    setNewToolDesc('');
    toast({ type: 'success', title: 'Tool Created', description: `Added ${toolDef.name} to agent.` });
  };

  // Attach Global MCP
  const handleAttachGlobalMcp = () => {
    const found = GLOBAL_MCP_SERVERS.find((m) => m.name === selectedGlobalMcp);
    if (!found) return;
    if (mcpServers.some((m) => m.name === found.name)) {
      toast({ type: 'info', title: 'Already Attached', description: `${found.name} is already attached.` });
      setShowAddMcpModal(false);
      return;
    }
    setMcpServers((prev) => [...prev, found]);
    setShowAddMcpModal(false);
    toast({
      type: 'success',
      title: 'MCP Server Attached',
      description: `Bound ${found.displayName || found.name} to agent.`,
    });
  };

  return (
    <div className="space-y-6">
      {/* Top Banner if Read-Only */}
      {!isEditable && (
        <div className="p-3 bg-amber-500/10 border border-amber-500/20 rounded-xl flex items-center gap-2.5 text-xs text-amber-300">
          <Lock className="w-4 h-4 text-amber-400 shrink-0" />
          <span>You have Viewer access. Tool creation, MCP attachment, and sandbox parameter modifications are disabled.</span>
        </div>
      )}

      {/* Top Action Bar */}
      <div className="flex items-center justify-between border-b border-slate-800 pb-3">
        <div>
          <h2 className="text-sm font-semibold text-white flex items-center gap-2">
            <Wrench className="w-4 h-4 text-emerald-400" />
            Model Context Protocol & Custom Worker Tools
          </h2>
          <p className="text-xs text-slate-400 mt-0.5">
            Configure external MCP servers, Python worker custom MCPs, and sandboxed tools with Human-in-the-Loop gates.
          </p>
        </div>

        {isEditable && (
          <div className="flex items-center gap-2">
            <Button
              variant="secondary"
              size="sm"
              icon={<Plus className="w-3.5 h-3.5 text-emerald-400" />}
              onClick={() => setShowAddMcpModal(true)}
            >
              Attach MCP Server
            </Button>

            <Button
              variant="secondary"
              size="sm"
              icon={<Code2 className="w-3.5 h-3.5 text-purple-400" />}
              onClick={() => setShowAddToolModal(true)}
            >
              New Python Tool
            </Button>

            <Button
              variant="primary"
              size="sm"
              icon={<Save className="w-3.5 h-3.5" />}
              onClick={handleSaveToolsConfig}
            >
              Save & Sync Spec
            </Button>
          </div>
        )}
      </div>

      {/* Section 1: Attached MCP Servers */}
      <div className="space-y-3">
        <div className="flex items-center justify-between">
          <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400 flex items-center gap-1.5">
            <Server className="w-3.5 h-3.5 text-emerald-400" />
            Attached MCP Servers ({mcpServers.length})
          </h3>
          <span className="text-[11px] text-slate-500 font-mono">Transports: SSE &bull; HTTP &bull; stdio</span>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
          {mcpServers.map((mcp) => {
            const probeInfo = mcpProbeResults[mcp.name];
            const isProbing = probingMcp === mcp.name;
            return (
              <Card
                key={mcp.name}
                className="space-y-3 flex flex-col justify-between"
              >
                <div>
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-sm text-white font-mono">{mcp.name}</span>
                        {mcp.isCustomWorkerMcp && (
                          <Badge variant="purple" size="xs">
                            Python Worker MCP
                          </Badge>
                        )}
                        <Badge variant="default" size="xs" className="uppercase">
                          {mcp.transport}
                        </Badge>
                      </div>
                      <p className="text-xs text-slate-300 mt-0.5">{mcp.displayName || mcp.name}</p>
                    </div>

                    <Button
                      variant="secondary"
                      size="xs"
                      disabled={isProbing}
                      loading={isProbing}
                      icon={!isProbing ? <Activity className="w-3 h-3 text-slate-400" /> : undefined}
                      onClick={() => probeMcpHealth(mcp)}
                    >
                      {isProbing ? 'Probing...' : 'Probe'}
                    </Button>
                  </div>

                  {mcp.url && (
                    <p className="text-[11px] font-mono text-slate-400 mt-2 truncate bg-slate-950 px-2 py-1 rounded border border-slate-800">
                      {mcp.url}
                    </p>
                  )}
                  {mcp.command && (
                    <p className="text-[11px] font-mono text-slate-400 mt-2 truncate bg-slate-950 px-2 py-1 rounded border border-slate-800">
                      $ {mcp.command}
                    </p>
                  )}

                  {probeInfo && (
                    <div className="mt-2.5 p-2 bg-emerald-500/10 border border-emerald-500/20 rounded-lg text-xs text-emerald-300 flex items-center justify-between">
                      <span className="flex items-center gap-1.5">
                        <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
                        Live Connection Verified
                      </span>
                      <span className="font-mono text-[11px]">{probeInfo.latencyMs} ms</span>
                    </div>
                  )}

                  {/* Discovered MCP Tools */}
                  {mcp.tools && mcp.tools.length > 0 && (
                    <div className="mt-3 pt-2.5 border-t border-slate-800/80 space-y-1.5">
                      <span className="text-[10px] font-mono uppercase tracking-wider text-slate-500">
                        Exposed MCP Tools ({mcp.tools.length})
                      </span>
                      <div className="space-y-1">
                        {mcp.tools.map((t) => (
                          <div key={t.name} className="text-xs bg-slate-950/60 p-1.5 rounded border border-slate-800">
                            <span className="font-mono text-emerald-400 font-semibold">{t.name}</span>
                            <p className="text-[11px] text-slate-400 mt-0.5">{t.description}</p>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}
                </div>

                <div className="pt-2 flex items-center justify-between text-[11px] text-slate-500 font-mono">
                  <span>Scope: {mcp.scope || 'tenant'}</span>
                  {mcp.requiredScopes && <span>Scopes: {mcp.requiredScopes.join(', ')}</span>}
                </div>
              </Card>
            );
          })}
        </div>
      </div>

      {/* Section 2: Custom Python Worker Tools & Live Sandbox */}
      <div className="space-y-4 pt-4 border-t border-slate-800">
        <div>
          <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400 flex items-center gap-1.5">
            <Terminal className="w-3.5 h-3.5 text-purple-400" />
            Custom Python Worker Tools & Execution Sandbox
          </h3>
          <p className="text-xs text-slate-400 mt-0.5">
            Execute local Python logic in containerized sandboxes with timeout protection and Human-in-the-Loop gating.
          </p>
        </div>

        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          {/* Tool Directory List (Left 5 cols) */}
          <div className="lg:col-span-5 space-y-2">
            {customTools.map((t) => {
              const isSelected = selectedToolForSandbox.name === t.name;
              return (
                <div
                  key={t.name}
                  onClick={() => {
                    setSelectedToolForSandbox(t);
                    setSandboxArgs(t.sampleArguments || '{\n  "query": "sample"\n}');
                  }}
                  className={cn(
                    'p-3.5 rounded-xl border transition-all cursor-pointer flex flex-col justify-between',
                    isSelected
                      ? 'border-purple-500/50 bg-purple-500/10'
                      : 'border-slate-800 bg-slate-900/60 hover:border-slate-700'
                  )}
                >
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-xs font-semibold text-white">{t.name}</span>
                        <Badge variant="default" size="xs" className="uppercase">
                          {t.type}
                        </Badge>
                      </div>
                      <p className="text-xs text-slate-300 mt-1">{t.description}</p>
                    </div>

                    {t.requireApproval ? (
                      <Badge variant="warning" size="xs" icon={<ShieldAlert className="w-3 h-3" />}>
                        HITL Gate
                      </Badge>
                    ) : (
                      <Badge variant="success" size="xs" icon={<ShieldCheck className="w-3 h-3" />}>
                        Auto-Run
                      </Badge>
                    )}
                  </div>

                  <div className="mt-2.5 pt-2 border-t border-slate-800/80 flex items-center justify-between text-[11px] font-mono text-slate-500">
                    <span>Timeout: {t.timeoutSeconds}s</span>
                    {t.entrypoint && <span className="truncate max-w-[180px]">{t.entrypoint}</span>}
                    {t.type === 'inline' && <span className="text-purple-400">Inline Python</span>}
                  </div>
                </div>
              );
            })}
          </div>

          {/* Sandbox Live Runner (Right 7 cols) */}
          <Card className="lg:col-span-7 space-y-4">
            <div className="flex items-center justify-between">
              <div>
                <h4 className="text-sm font-semibold text-white flex items-center gap-2">
                  <Play className="w-4 h-4 text-emerald-400" />
                  Live Sandbox Runner: <span className="font-mono text-emerald-400">{selectedToolForSandbox.name}</span>
                </h4>
                <p className="text-xs text-slate-400 mt-0.5">
                  Sends arguments directly to <span className="font-mono text-slate-300">agent-python-worker-1</span> via FastAPI sandbox.
                </p>
              </div>

              <Button
                variant="primary"
                size="sm"
                loading={runningSandbox}
                icon={!runningSandbox ? <Play className="w-3.5 h-3.5" /> : undefined}
                onClick={() => executeSandboxTool(selectedToolForSandbox, sandboxArgs)}
              >
                {runningSandbox ? 'Executing in Worker...' : 'Execute in Sandbox'}
              </Button>
            </div>

            {/* Python Code preview if inline */}
            {selectedToolForSandbox.type === 'inline' && selectedToolForSandbox.inlineCode && (
              <div className="space-y-1">
                <span className="text-[10px] font-mono uppercase text-slate-400">Python Sandbox Code</span>
                <pre className="p-3 bg-slate-950 rounded-lg border border-slate-800 font-mono text-xs text-slate-200 overflow-x-auto max-h-36">
                  {selectedToolForSandbox.inlineCode}
                </pre>
              </div>
            )}

            {/* JSON Input Arguments */}
            <div className="space-y-1">
              <span className="text-[10px] font-mono uppercase text-slate-400">Tool Arguments (JSON Payload)</span>
              <textarea
                rows={4}
                value={sandboxArgs}
                onChange={(e) => setSandboxArgs(e.target.value)}
                placeholder='{"key": "value"}'
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-3 font-mono text-xs text-emerald-300 focus:outline-none focus:border-emerald-500"
              />
            </div>

            {/* Execution Result Output */}
            {sandboxResult && (
              <div className="space-y-1.5 pt-2 border-t border-slate-800">
                <div className="flex items-center justify-between text-xs">
                  <span className="font-medium text-slate-300 flex items-center gap-1.5">
                    {sandboxResult.success ? (
                      <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
                    ) : (
                      <AlertCircle className="w-3.5 h-3.5 text-red-400" />
                    )}
                    Sandbox Outcome: {sandboxResult.success ? 'Success' : 'Execution Failed'}
                  </span>
                  <span className="font-mono text-[11px] text-slate-400">Duration: {sandboxResult.durationMs}ms</span>
                </div>

                <pre
                  className={cn(
                    'p-3 rounded-lg border font-mono text-xs overflow-x-auto max-h-48',
                    sandboxResult.success
                      ? 'bg-emerald-950/20 border-emerald-500/30 text-emerald-300'
                      : 'bg-red-950/20 border-red-500/30 text-red-300'
                  )}
                >
                  {sandboxResult.output
                    ? JSON.stringify(sandboxResult.output, null, 2)
                    : sandboxResult.error}
                </pre>
              </div>
            )}
          </Card>
        </div>
      </div>

      {/* Add Custom Python Tool Modal */}
      <Modal
        isOpen={showAddToolModal}
        onClose={() => setShowAddToolModal(false)}
        title="Add Custom Python Tool"
        description="Define a sandboxed execution function for this agent."
        icon={<Code2 className="w-5 h-5 text-purple-400" />}
        maxWidth="lg"
      >
        <div className="space-y-3">
          <div>
            <label className="text-xs text-slate-300 font-medium block mb-1">Tool Function Name</label>
            <input
              type="text"
              placeholder="e.g. check_order_status"
              value={newToolName}
              onChange={(e) => setNewToolName(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
            />
          </div>

          <div>
            <label className="text-xs text-slate-300 font-medium block mb-1">Description</label>
            <input
              type="text"
              placeholder="Describes what the tool accomplishes"
              value={newToolDesc}
              onChange={(e) => setNewToolDesc(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs text-white focus:outline-none focus:border-emerald-500"
            />
          </div>

          <div className="flex items-center gap-4">
            <label className="text-xs text-slate-300 font-medium">Tool Type:</label>
            <label className="text-xs text-slate-300 flex items-center gap-1.5 cursor-pointer">
              <input
                type="radio"
                checked={newToolType === 'inline'}
                onChange={() => setNewToolType('inline')}
              />
              <span>Inline Python Code</span>
            </label>
            <label className="text-xs text-slate-300 flex items-center gap-1.5 cursor-pointer">
              <input
                type="radio"
                checked={newToolType === 'entrypoint'}
                onChange={() => setNewToolType('entrypoint')}
              />
              <span>File Module Entrypoint</span>
            </label>
          </div>

          {newToolType === 'inline' ? (
            <div>
              <label className="text-xs text-slate-300 font-medium block mb-1">Python Function Code</label>
              <textarea
                rows={6}
                value={newToolCode}
                onChange={(e) => setNewToolCode(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-3 font-mono text-xs text-purple-300 focus:outline-none focus:border-purple-500"
              />
            </div>
          ) : (
            <div>
              <label className="text-xs text-slate-300 font-medium block mb-1">Entrypoint Path</label>
              <input
                type="text"
                placeholder="tools/billing.py:process_refund"
                defaultValue={`tools/${newToolName || 'tool'}.py:run`}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
              />
            </div>
          )}

          <label className="flex items-center gap-2 p-3 bg-slate-950 rounded-lg border border-slate-800 cursor-pointer">
            <input
              type="checkbox"
              checked={newToolRequireApproval}
              onChange={(e) => setNewToolRequireApproval(e.target.checked)}
              className="rounded border-slate-700 text-amber-500 focus:ring-0"
            />
            <span className="text-xs text-slate-300">
              Require Human-in-the-Loop (HITL) Approval before tool execution
            </span>
          </label>
        </div>

        <div className="flex justify-end gap-2 pt-3 border-t border-slate-800/80">
          <Button variant="secondary" size="sm" onClick={() => setShowAddToolModal(false)}>
            Cancel
          </Button>
          <Button variant="primary" size="sm" onClick={handleCreateCustomTool}>
            Create Tool
          </Button>
        </div>
      </Modal>

      {/* Attach MCP Modal */}
      <Modal
        isOpen={showAddMcpModal}
        onClose={() => setShowAddMcpModal(false)}
        title="Attach Model Context Protocol (MCP) Server"
        description="Binding an MCP server exposes its external tools and structured RPC methods to this agent."
        icon={<Server className="w-5 h-5 text-emerald-400" />}
        maxWidth="md"
      >
        <div className="space-y-3">
          <label className="text-xs text-slate-300 font-medium block">Select Registered MCP Server</label>
          <select
            value={selectedGlobalMcp}
            onChange={(e) => setSelectedGlobalMcp(e.target.value)}
            className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2.5 text-xs text-white focus:outline-none focus:border-emerald-500"
          >
            {GLOBAL_MCP_SERVERS.map((m) => (
              <option key={m.name} value={m.name}>
                {m.displayName || m.name} ({m.transport.toUpperCase()})
              </option>
            ))}
          </select>

          <div className="p-3 bg-slate-950 rounded-lg border border-slate-800 text-xs text-slate-400 space-y-1">
            <p>
              Binding an MCP server exposes its external tools and structured RPC methods to this agent.
            </p>
            <p className="text-[11px] text-emerald-400 font-mono">
              Supported: SSE, stdio sub-processes, and Python Worker Custom MCPs.
            </p>
          </div>
        </div>

        <div className="flex justify-end gap-2 pt-3 border-t border-slate-800/80">
          <Button variant="secondary" size="sm" onClick={() => setShowAddMcpModal(false)}>
            Cancel
          </Button>
          <Button variant="primary" size="sm" onClick={handleAttachGlobalMcp}>
            Attach to Agent
          </Button>
        </div>
      </Modal>
    </div>
  );
};
