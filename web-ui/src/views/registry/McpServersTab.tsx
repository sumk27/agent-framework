import React, { useState } from 'react';
import { Server, Activity, Plus } from 'lucide-react';
import { GLOBAL_MCP_SERVERS } from '../../api/agents';
import { MCPDefinition } from '../../api/types';
import { ApiClient } from '../../api/client';
import { useToast } from '../../components/Toast';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { Modal } from '../../components/ui/Modal';

interface McpServersTabProps {
  isSystemAdmin: boolean;
}

export const McpServersTab: React.FC<McpServersTabProps> = ({ isSystemAdmin }) => {
  const { toast } = useToast();
  const [mcps, setMcps] = useState<MCPDefinition[]>(GLOBAL_MCP_SERVERS);
  const [probingMcp, setProbingMcp] = useState<string | null>(null);

  // New MCP Modal State
  const [showAddMcpModal, setShowAddMcpModal] = useState(false);
  const [newMcpName, setNewMcpName] = useState('');
  const [newMcpDisplay, setNewMcpDisplay] = useState('');
  const [newMcpTransport, setNewMcpTransport] = useState<'sse' | 'http' | 'stdio'>('sse');
  const [newMcpUrl, setNewMcpUrl] = useState('');
  const [newMcpCommand, setNewMcpCommand] = useState('');
  const [newMcpHealthPath, setNewMcpHealthPath] = useState('/health');
  const [newMcpIsWorkerCustom, setNewMcpIsWorkerCustom] = useState(false);

  const handleTestMcp = async (mcp: MCPDefinition) => {
    setProbingMcp(mcp.name);
    try {
      const res = await ApiClient.probeMcpHealth(mcp);
      setMcps((prev) =>
        prev.map((m) =>
          m.name === mcp.name
            ? { ...m, latencyMs: res.latencyMs, status: res.healthy ? 'healthy' : 'degraded' }
            : m
        )
      );
      toast({
        type: res.healthy ? 'success' : 'error',
        title: res.healthy ? 'MCP Server Healthy' : 'Probe Error',
        description: `${mcp.displayName || mcp.name} verified in ${res.latencyMs}ms.`,
      });
    } catch (err) {
      toast({ type: 'error', title: 'Probe Error', description: String(err) });
    } finally {
      setProbingMcp(null);
    }
  };

  const handleRegisterMcp = () => {
    if (!newMcpName.trim()) {
      toast({ type: 'error', title: 'Name Required', description: 'Enter an MCP server name.' });
      return;
    }
    const def: MCPDefinition = {
      name: newMcpName.trim(),
      displayName: newMcpDisplay || newMcpName,
      transport: newMcpTransport,
      url: newMcpTransport !== 'stdio' ? newMcpUrl : undefined,
      command: newMcpTransport === 'stdio' ? newMcpCommand : undefined,
      healthCheckPath: newMcpHealthPath,
      isCustomWorkerMcp: newMcpIsWorkerCustom,
      status: 'healthy',
      latencyMs: 12,
      scope: 'tenant',
      tools: [{ name: `${newMcpName}_query`, description: 'Custom MCP endpoint query tool' }],
    };
    setMcps((prev) => [...prev, def]);
    setShowAddMcpModal(false);
    setNewMcpName('');
    setNewMcpDisplay('');
    setNewMcpUrl('');
    toast({ type: 'success', title: 'MCP Server Registered', description: `${def.displayName} registered.` });
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <div>
          <h2 className="text-sm font-semibold text-white">Registered Model Context Protocol Servers</h2>
          <p className="text-xs text-slate-400">
            Any agent in this cluster can attach to these MCP servers to invoke specialized RPC tools.
          </p>
        </div>

        {isSystemAdmin && (
          <Button
            variant="primary"
            size="sm"
            icon={<Plus className="w-3.5 h-3.5" />}
            onClick={() => setShowAddMcpModal(true)}
          >
            Register New MCP Server
          </Button>
        )}
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        {mcps.map((mcp) => {
          const isProbing = probingMcp === mcp.name;
          return (
            <Card
              key={mcp.name}
              className="space-y-4 flex flex-col justify-between"
            >
              <div className="space-y-3">
                <div className="flex items-start justify-between">
                  <div>
                    <div className="flex items-center gap-2">
                      <h3 className="font-semibold text-sm text-white font-mono">{mcp.name}</h3>
                      {mcp.isCustomWorkerMcp && (
                        <Badge variant="purple" size="xs">
                          Python Worker Custom MCP
                        </Badge>
                      )}
                      <Badge variant="default" size="xs" className="uppercase">
                        {mcp.transport}
                      </Badge>
                    </div>
                    <p className="text-xs text-slate-300 mt-1">{mcp.displayName}</p>
                  </div>

                  <Button
                    variant="secondary"
                    size="xs"
                    loading={isProbing}
                    disabled={isProbing}
                    icon={!isProbing ? <Activity className="w-3 h-3 text-slate-400" /> : undefined}
                    onClick={() => handleTestMcp(mcp)}
                  >
                    {isProbing ? 'Checking...' : 'Probe Health'}
                  </Button>
                </div>

                {mcp.url && (
                  <div className="p-2 bg-slate-950 rounded border border-slate-800 font-mono text-xs text-slate-300 truncate">
                    {mcp.url}
                  </div>
                )}
                {mcp.command && (
                  <div className="p-2 bg-slate-950 rounded border border-slate-800 font-mono text-xs text-slate-300 truncate">
                    $ {mcp.command}
                  </div>
                )}

                {/* Discovered Tools */}
                {mcp.tools && (
                  <div className="space-y-1.5">
                    <span className="text-[10px] font-mono uppercase text-slate-500">
                      Exported Tools ({mcp.tools.length})
                    </span>
                    <div className="space-y-1">
                      {mcp.tools.map((t) => (
                        <div key={t.name} className="p-2 bg-slate-950/70 rounded border border-slate-800 text-xs">
                          <span className="font-mono text-emerald-400 font-semibold">{t.name}</span>
                          <p className="text-[11px] text-slate-400 mt-0.5">{t.description}</p>
                        </div>
                      ))}
                    </div>
                  </div>
                )}
              </div>

              <div className="pt-3 border-t border-slate-800/80 flex items-center justify-between text-xs font-mono text-slate-400">
                <span className="flex items-center gap-1.5">
                  <span className="w-2 h-2 rounded-full bg-emerald-400" />
                  Status: {mcp.status || 'healthy'} ({mcp.latencyMs || 10}ms)
                </span>
                <span>Scope: {mcp.scope || 'tenant'}</span>
              </div>
            </Card>
          );
        })}
      </div>

      {/* Register New MCP Modal */}
      <Modal
        isOpen={showAddMcpModal}
        onClose={() => setShowAddMcpModal(false)}
        title="Register New Model Context Protocol Server"
        description="Add a new MCP server specification to the cluster registry."
        icon={<Server className="w-5 h-5 text-emerald-400" />}
        maxWidth="lg"
      >
        <div className="space-y-3">
          <div>
            <label className="text-xs text-slate-300 font-medium block mb-1">Server Unique Name</label>
            <input
              type="text"
              placeholder="e.g. sentry-mcp"
              value={newMcpName}
              onChange={(e) => setNewMcpName(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
            />
          </div>

          <div>
            <label className="text-xs text-slate-300 font-medium block mb-1">Display Title</label>
            <input
              type="text"
              placeholder="e.g. Sentry Error Monitoring MCP"
              value={newMcpDisplay}
              onChange={(e) => setNewMcpDisplay(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs text-white focus:outline-none focus:border-emerald-500"
            />
          </div>

          <div className="flex items-center gap-4">
            <label className="text-xs text-slate-300 font-medium">Transport:</label>
            {(['sse', 'http', 'stdio'] as const).map((t) => (
              <label key={t} className="text-xs text-slate-300 flex items-center gap-1.5 cursor-pointer">
                <input
                  type="radio"
                  checked={newMcpTransport === t}
                  onChange={() => setNewMcpTransport(t)}
                />
                <span className="uppercase">{t}</span>
              </label>
            ))}
          </div>

          {newMcpTransport !== 'stdio' ? (
            <div>
              <label className="text-xs text-slate-300 font-medium block mb-1">Endpoint URL</label>
              <input
                type="text"
                placeholder="https://mcp.internal/rpc"
                value={newMcpUrl}
                onChange={(e) => setNewMcpUrl(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
              />
            </div>
          ) : (
            <div>
              <label className="text-xs text-slate-300 font-medium block mb-1">Process Command</label>
              <input
                type="text"
                placeholder="npx -y @modelcontextprotocol/server-postgres ..."
                value={newMcpCommand}
                onChange={(e) => setNewMcpCommand(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
              />
            </div>
          )}

          <div>
            <label className="text-xs text-slate-300 font-medium block mb-1">Health Check Path</label>
            <input
              type="text"
              placeholder="/health"
              value={newMcpHealthPath}
              onChange={(e) => setNewMcpHealthPath(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
            />
          </div>

          <label className="flex items-center gap-2 p-3 bg-slate-950 rounded-lg border border-slate-800 cursor-pointer">
            <input
              type="checkbox"
              checked={newMcpIsWorkerCustom}
              onChange={(e) => setNewMcpIsWorkerCustom(e.target.checked)}
              className="rounded border-slate-700 text-purple-500 focus:ring-0"
            />
            <span className="text-xs text-slate-300">
              This MCP server is hosted inside the Python Worker cluster (Custom FastMCP)
            </span>
          </label>
        </div>

        <div className="flex justify-end gap-2 pt-3 border-t border-slate-800/80">
          <Button variant="secondary" size="sm" onClick={() => setShowAddMcpModal(false)}>
            Cancel
          </Button>
          <Button variant="primary" size="sm" onClick={handleRegisterMcp}>
            Register MCP Server
          </Button>
        </div>
      </Modal>
    </div>
  );
};
