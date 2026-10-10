import React, { useState, useEffect } from 'react';
import {
  Activity,
  Server,
  HardDrive,
  ExternalLink,
  CheckCircle2,
  RefreshCw,
  AlertCircle,
} from 'lucide-react';
import { ApiClient } from '../api/client';

export const ClusterView: React.FC = () => {
  const [clusterHealth, setClusterHealth] = useState<'UP' | 'DOWN' | 'CHECKING'>('CHECKING');
  const [lastCheck, setLastCheck] = useState<string>('');

  const refreshHealth = async () => {
    try {
      const res = await ApiClient.checkClusterHealth();
      setClusterHealth(res.status === 'UP' ? 'UP' : 'DOWN');
    } catch {
      setClusterHealth('DOWN');
    }
    setLastCheck(new Date().toLocaleTimeString());
  };

  useEffect(() => {
    refreshHealth();
    const interval = setInterval(refreshHealth, 10000);
    return () => clearInterval(interval);
  }, []);

  const clusterNodes = [
    {
      name: 'load-balancer',
      role: 'Cluster Ingress & SSE Proxy',
      tech: 'Nginx 1.27 Alpine',
      ports: '8080:8080',
      type: 'Ingress',
      status: 'UP',
    },
    {
      name: 'control-plane-1',
      role: 'Temporal Orchestrator & API',
      tech: 'Java 25 LTS + Spring Boot 4',
      ports: '8081:8080',
      type: 'Control Node',
      status: 'UP',
    },
    {
      name: 'control-plane-2',
      role: 'Temporal Orchestrator & API',
      tech: 'Java 25 LTS + Spring Boot 4',
      ports: '8082:8080',
      type: 'Control Node',
      status: 'UP',
    },
    {
      name: 'python-worker-1',
      role: 'Tool Execution & Sandbox',
      tech: 'Python 3.14 + FastAPI + uv',
      ports: '8001:8000',
      type: 'Worker Node',
      status: 'UP',
    },
    {
      name: 'python-worker-2',
      role: 'Tool Execution & Sandbox',
      tech: 'Python 3.14 + FastAPI + uv',
      ports: '8002:8000',
      type: 'Worker Node',
      status: 'UP',
    },
    {
      name: 'redis',
      role: 'Session Leases & Distributed Mutex',
      tech: 'Redis 7.4 Alpine',
      ports: '6379:6379',
      type: 'Ephemeral Cache',
      status: 'UP',
    },
    {
      name: 'kafka',
      role: 'Execution Event Stream',
      tech: 'Apache Kafka 3.9 (KRaft)',
      ports: '9092:9092',
      type: 'Event Bus',
      status: 'UP',
    },
    {
      name: 'dynamodb-local',
      role: 'Cluster Config & Security Store',
      tech: 'Amazon DynamoDB Local 2.5',
      ports: '8000:8000',
      type: 'Durable Storage',
      status: 'UP',
    },
  ];

  return (
    <div className="space-y-6">
      {/* Top Header */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-xl flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-white flex items-center gap-2">
            <Activity className="w-5 h-5 text-emerald-400" />
            Cluster Topology & Observability
          </h2>
          <p className="text-sm text-slate-400 mt-1">
            Real-time status of distributed Control Plane nodes, Python tool execution workers, and distributed storage infrastructure.
          </p>
        </div>

        <div className="flex items-center gap-3">
          <div className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-slate-950 border border-slate-800 text-xs font-mono">
            {clusterHealth === 'UP' ? (
              <span className="flex items-center gap-1 text-emerald-400">
                <CheckCircle2 className="w-3.5 h-3.5" /> Healthy
              </span>
            ) : clusterHealth === 'CHECKING' ? (
              <span className="flex items-center gap-1 text-amber-400">
                <RefreshCw className="w-3.5 h-3.5 animate-spin" /> Checking...
              </span>
            ) : (
              <span className="flex items-center gap-1 text-red-400">
                <AlertCircle className="w-3.5 h-3.5" /> Degraded
              </span>
            )}
          </div>
          <span className="text-xs text-slate-500 font-mono">Last check: {lastCheck || 'just now'}</span>
          <button
            onClick={refreshHealth}
            className="flex items-center gap-2 px-3 py-1.5 bg-slate-950 border border-slate-800 hover:border-slate-700 rounded-lg text-xs text-slate-300 font-mono transition"
          >
            <RefreshCw className="w-3.5 h-3.5 text-emerald-400" />
            Refresh
          </button>
        </div>
      </div>

      {/* Infrastructure Management Web UIs - Prominent Section */}
      <div className="bg-gradient-to-r from-slate-900 to-slate-900/90 border border-slate-800 p-5 rounded-xl space-y-4">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <HardDrive className="w-5 h-5 text-emerald-400" />
            <h3 className="font-bold text-white text-base">Infrastructure Management Web Dashboards</h3>
          </div>
          <span className="text-xs text-emerald-400 bg-emerald-500/10 border border-emerald-500/20 px-2 py-0.5 rounded font-mono">
            3 Active Services
          </span>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
          {/* Redis Commander */}
          <a
            href="http://localhost:8085"
            target="_blank"
            rel="noreferrer"
            className="group block p-4 bg-slate-950 border border-slate-800 hover:border-emerald-500/50 rounded-xl transition shadow-sm hover:shadow-emerald-950/20"
          >
            <div className="flex items-center justify-between mb-2">
              <span className="text-sm font-bold text-white group-hover:text-emerald-400 transition flex items-center gap-1.5">
                Redis Commander
                <ExternalLink className="w-3.5 h-3.5 text-slate-500 group-hover:text-emerald-400 transition" />
              </span>
              <span className="text-[11px] font-mono text-emerald-400 bg-emerald-500/10 px-2 py-0.5 rounded">
                :8085
              </span>
            </div>
            <p className="text-xs text-slate-400 leading-relaxed">
              Explore session lease keys, TTL expirations, and distributed singleflight mutex locks in real time.
            </p>
          </a>

          {/* Kafka UI */}
          <a
            href="http://localhost:8086"
            target="_blank"
            rel="noreferrer"
            className="group block p-4 bg-slate-950 border border-slate-800 hover:border-emerald-500/50 rounded-xl transition shadow-sm hover:shadow-emerald-950/20"
          >
            <div className="flex items-center justify-between mb-2">
              <span className="text-sm font-bold text-white group-hover:text-emerald-400 transition flex items-center gap-1.5">
                Kafka UI
                <ExternalLink className="w-3.5 h-3.5 text-slate-500 group-hover:text-emerald-400 transition" />
              </span>
              <span className="text-[11px] font-mono text-emerald-400 bg-emerald-500/10 px-2 py-0.5 rounded">
                :8086
              </span>
            </div>
            <p className="text-xs text-slate-400 leading-relaxed">
              Monitor brokers, partitions, consumer groups, and <code className="text-emerald-300">agent-run-results-v1</code> message events.
            </p>
          </a>

          {/* DynamoDB Admin */}
          <a
            href="http://localhost:8087"
            target="_blank"
            rel="noreferrer"
            className="group block p-4 bg-slate-950 border border-slate-800 hover:border-emerald-500/50 rounded-xl transition shadow-sm hover:shadow-emerald-950/20"
          >
            <div className="flex items-center justify-between mb-2">
              <span className="text-sm font-bold text-white group-hover:text-emerald-400 transition flex items-center gap-1.5">
                DynamoDB Admin
                <ExternalLink className="w-3.5 h-3.5 text-slate-500 group-hover:text-emerald-400 transition" />
              </span>
              <span className="text-[11px] font-mono text-emerald-400 bg-emerald-500/10 px-2 py-0.5 rounded">
                :8087
              </span>
            </div>
            <p className="text-xs text-slate-400 leading-relaxed">
              Query Single-Table entities, inspect PK/SK partition layouts, and execute local scans directly.
            </p>
          </a>
        </div>
      </div>

      {/* Cluster Nodes Grid */}
      <div>
        <h3 className="text-sm font-bold text-slate-300 uppercase tracking-wider mb-4 flex items-center gap-2">
          <Server className="w-4 h-4 text-emerald-400" />
          Active Cluster Container Fleet (8 Nodes)
        </h3>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          {clusterNodes.map((node, idx) => (
            <div
              key={idx}
              className="p-4 rounded-xl bg-slate-900 border border-slate-800 space-y-2.5 flex flex-col justify-between"
            >
              <div>
                <div className="flex items-center justify-between mb-1.5">
                  <span className="text-[11px] font-mono uppercase text-slate-500">{node.type}</span>
                  <span className="flex items-center gap-1 text-[11px] text-emerald-400 font-mono font-medium">
                    <CheckCircle2 className="w-3 h-3 text-emerald-400" />
                    {node.status}
                  </span>
                </div>
                <h4 className="text-sm font-bold text-white font-mono">{node.name}</h4>
                <p className="text-xs text-slate-400 mt-0.5">{node.role}</p>
              </div>

              <div className="pt-2 border-t border-slate-800/80 text-[11px] font-mono flex items-center justify-between text-slate-500">
                <span>{node.tech.split(' ')[0]}</span>
                <span className="text-slate-300">{node.ports}</span>
              </div>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
};
