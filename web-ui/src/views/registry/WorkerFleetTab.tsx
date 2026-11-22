import React, { useState } from 'react';
import { Terminal, Play, CheckCircle2 } from 'lucide-react';
import { ApiClient } from '../../api/client';
import { useToast } from '../../components/Toast';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';

export const WorkerFleetTab: React.FC = () => {
  const { toast } = useToast();
  const [sandboxCode, setSandboxCode] = useState(
    `def run(x: int, y: int) -> dict:\n    import math\n    return {\n        "hypot": math.hypot(x, y),\n        "product": x * y,\n        "status": "COMPUTED_ON_PYTHON_WORKER"\n    }`
  );
  const [sandboxArgs, setSandboxArgs] = useState('{\n  "x": 3,\n  "y": 4\n}');
  const [sandboxRunning, setSandboxRunning] = useState(false);
  const [sandboxResult, setSandboxResult] = useState<unknown | null>(null);

  const handleRunGlobalSandbox = async () => {
    setSandboxRunning(true);
    setSandboxResult(null);
    try {
      let parsedArgs: Record<string, unknown> = {};
      if (sandboxArgs.trim()) {
        parsedArgs = JSON.parse(sandboxArgs);
      }
      const res = await ApiClient.executeWorkerTool({
        name: 'adhoc_sandbox_test',
        inline_code: sandboxCode,
        arguments: parsedArgs,
        timeout_seconds: 15,
      });
      setSandboxResult(res);
      if (res.success) {
        toast({ type: 'success', title: 'Executed on Worker', description: `Finished in ${res.durationMs}ms.` });
      } else {
        toast({ type: 'error', title: 'Execution Failed', description: res.error || 'Worker error' });
      }
    } catch (err) {
      toast({ type: 'error', title: 'Sandbox Error', description: String(err) });
    } finally {
      setSandboxRunning(false);
    }
  };

  return (
    <div className="space-y-6">
      {/* Worker Node Fleet Status */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <Card className="space-y-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <div className="w-2.5 h-2.5 rounded-full bg-emerald-400" />
              <h3 className="font-semibold text-sm text-white font-mono">agent-python-worker-1</h3>
            </div>
            <Badge variant="success" size="xs">
              HEALTHY (UP)
            </Badge>
          </div>
          <p className="text-xs text-slate-400">
            Stateless distributed execution worker running in Docker container network.
          </p>
          <div className="grid grid-cols-2 gap-2 text-xs font-mono text-slate-300 bg-slate-950 p-2.5 rounded border border-slate-800">
            <div>Port: <span className="text-white">8001:8000</span></div>
            <div>Runtime: <span className="text-emerald-400">Python 3.14</span></div>
            <div>Sandbox: <span className="text-purple-400">Active</span></div>
            <div>FastMCP: <span className="text-emerald-400">Mounted</span></div>
          </div>
        </Card>

        <Card className="space-y-3">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <div className="w-2.5 h-2.5 rounded-full bg-emerald-400" />
              <h3 className="font-semibold text-sm text-white font-mono">agent-python-worker-2</h3>
            </div>
            <Badge variant="success" size="xs">
              HEALTHY (UP)
            </Badge>
          </div>
          <p className="text-xs text-slate-400">
            High-availability secondary worker node ready for concurrent distributed execution.
          </p>
          <div className="grid grid-cols-2 gap-2 text-xs font-mono text-slate-300 bg-slate-950 p-2.5 rounded border border-slate-800">
            <div>Port: <span className="text-white">8002:8000</span></div>
            <div>Runtime: <span className="text-emerald-400">Python 3.14</span></div>
            <div>Sandbox: <span className="text-purple-400">Active</span></div>
            <div>FastMCP: <span className="text-emerald-400">Mounted</span></div>
          </div>
        </Card>
      </div>

      {/* Interactive Cluster Sandbox Tester */}
      <Card className="space-y-4">
        <div className="flex items-center justify-between">
          <div>
            <h3 className="text-sm font-semibold text-white flex items-center gap-2">
              <Terminal className="w-4 h-4 text-purple-400" />
              Live Python Worker Code Sandbox
            </h3>
            <p className="text-xs text-slate-400 mt-0.5">
              Execute Python code directly inside the container worker sandbox with memory, CPU, and timeout enforcement.
            </p>
          </div>

          <Button
            variant="primary"
            size="sm"
            loading={sandboxRunning}
            icon={!sandboxRunning ? <Play className="w-3.5 h-3.5" /> : undefined}
            onClick={handleRunGlobalSandbox}
          >
            {sandboxRunning ? 'Executing...' : 'Run on Worker Node'}
          </Button>
        </div>

        <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
          <div className="space-y-1.5">
            <span className="text-[10px] font-mono uppercase text-slate-400">Python Code (def run)</span>
            <textarea
              rows={8}
              value={sandboxCode}
              onChange={(e) => setSandboxCode(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg p-3 font-mono text-xs text-purple-300 focus:outline-none focus:border-purple-500"
            />
          </div>

          <div className="space-y-1.5">
            <span className="text-[10px] font-mono uppercase text-slate-400">Arguments (JSON Payload)</span>
            <textarea
              rows={8}
              value={sandboxArgs}
              onChange={(e) => setSandboxArgs(e.target.value)}
              className="w-full bg-slate-950 border border-slate-800 rounded-lg p-3 font-mono text-xs text-emerald-300 focus:outline-none focus:border-emerald-500"
            />
          </div>
        </div>

        {Boolean(sandboxResult) && (
          <div className="space-y-1.5 pt-2 border-t border-slate-800">
            <span className="text-xs font-medium text-slate-300 flex items-center gap-1.5">
              <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />
              Execution Sandbox Output:
            </span>
            <pre className="p-3 bg-slate-950 rounded-lg border border-slate-800 font-mono text-xs text-emerald-300 overflow-x-auto max-h-48">
              {JSON.stringify(sandboxResult, null, 2)}
            </pre>
          </div>
        )}
      </Card>
    </div>
  );
};
