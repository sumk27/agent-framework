import React from 'react';
import {
  Server,
  HardDrive,
  ExternalLink,
  RefreshCw,
} from 'lucide-react';
import { useClusterHealth } from '../hooks/useClusterHealth';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

export const ClusterView: React.FC = () => {
  const { status: clusterHealth, lastChecked, refresh } = useClusterHealth({ intervalMs: 10000 });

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
    {
      name: 'clickhouse',
      role: 'OLAP Analytics & Snapshot Engine',
      tech: 'ClickHouse 24.8 Alpine',
      ports: '8123:8123, 9000:9000',
      type: 'Analytics Store',
      status: 'UP',
    },
    {
      name: 'clickhouse-ui',
      role: 'ClickHouse Web Analytics Studio',
      tech: 'CH-UI 2.33',
      ports: '8088:3488',
      type: 'Analytics UI',
      status: 'UP',
    },
    {
      name: 'temporal',
      role: 'Durable Workflow Orchestrator',
      tech: 'Temporal 1.24',
      ports: '7233:7233',
      type: 'Workflow Engine',
      status: 'UP',
    },
  ];

  return (
    <div className="max-w-6xl mx-auto space-y-5 py-2">
      {/* Top Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-3 border-b border-zinc-800/60">
        <div>
          <h1 className="text-base font-semibold text-zinc-100 tracking-tight">Cluster Topology</h1>
          <p className="text-xs text-zinc-500 mt-0.5">
            Distributed Control Plane nodes, Python tool execution workers, and storage infrastructure.
          </p>
        </div>

        <div className="flex items-center gap-2.5">
          <div className="flex items-center gap-1.5 px-2.5 py-1 rounded-md text-xs border border-zinc-800/70 bg-zinc-900/40">
            <span
              className={cn(
                'w-1.5 h-1.5 rounded-full',
                clusterHealth === 'UP' ? 'bg-emerald-400' : 'bg-amber-400'
              )}
            />
            <span className="text-zinc-300 font-medium">
              {clusterHealth === 'UP' ? 'All Systems Operational' : 'Checking Cluster'}
            </span>
            <span className="text-zinc-500 text-[11px] ml-1">
              {lastChecked ? `Checked ${lastChecked}` : ''}
            </span>
          </div>

          <Button
            variant="secondary"
            size="sm"
            icon={<RefreshCw className="w-3 h-3 text-zinc-400" />}
            onClick={() => refresh()}
          >
            Refresh
          </Button>
        </div>
      </div>

      {/* External Management Dashboards */}
      <div className="space-y-2">
        <span className="text-[11px] font-medium text-zinc-500 uppercase tracking-wider">
          Infrastructure Dashboards
        </span>
        <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
          <a
            href="http://localhost:8088"
            target="_blank"
            rel="noreferrer"
            className="group block p-3.5 bg-zinc-900/30 border border-zinc-800/70 hover:border-zinc-700/80 rounded-xl transition"
          >
            <div className="flex items-center justify-between mb-1">
              <span className="text-xs font-medium text-zinc-200 group-hover:text-white transition flex items-center gap-1.5">
                ClickHouse UI
                <ExternalLink className="w-3 h-3 text-zinc-500" />
              </span>
              <span className="text-[10px] font-mono text-zinc-500">:8088</span>
            </div>
            <p className="text-[11px] text-zinc-400 leading-relaxed">
              CH-UI analytics dashboard, visual query builder, and execution event metrics.
            </p>
          </a>

          <a
            href="http://localhost:8123/play"
            target="_blank"
            rel="noreferrer"
            className="group block p-3.5 bg-zinc-900/30 border border-zinc-800/70 hover:border-zinc-700/80 rounded-xl transition"
          >
            <div className="flex items-center justify-between mb-1">
              <span className="text-xs font-medium text-zinc-200 group-hover:text-white transition flex items-center gap-1.5">
                ClickHouse Play
                <ExternalLink className="w-3 h-3 text-zinc-500" />
              </span>
              <span className="text-[10px] font-mono text-zinc-500">:8123/play</span>
            </div>
            <p className="text-[11px] text-zinc-400 leading-relaxed">
              Native interactive SQL query workspace, system logs, and table browser.
            </p>
          </a>

          <a
            href="http://localhost:8233"
            target="_blank"
            rel="noreferrer"
            className="group block p-3.5 bg-zinc-900/30 border border-zinc-800/70 hover:border-zinc-700/80 rounded-xl transition"
          >
            <div className="flex items-center justify-between mb-1">
              <span className="text-xs font-medium text-zinc-200 group-hover:text-white transition flex items-center gap-1.5">
                Temporal UI
                <ExternalLink className="w-3 h-3 text-zinc-500" />
              </span>
              <span className="text-[10px] font-mono text-zinc-500">:8233</span>
            </div>
            <p className="text-[11px] text-zinc-400 leading-relaxed">
              Durable workflows, step execution timelines, and human approval gates.
            </p>
          </a>

          <a
            href="http://localhost:8085"
            target="_blank"
            rel="noreferrer"
            className="group block p-3.5 bg-zinc-900/30 border border-zinc-800/70 hover:border-zinc-700/80 rounded-xl transition"
          >
            <div className="flex items-center justify-between mb-1">
              <span className="text-xs font-medium text-zinc-200 group-hover:text-white transition flex items-center gap-1.5">
                Redis Commander
                <ExternalLink className="w-3 h-3 text-zinc-500" />
              </span>
              <span className="text-[10px] font-mono text-zinc-500">:8085</span>
            </div>
            <p className="text-[11px] text-zinc-400 leading-relaxed">
              Session lease keys, TTL expirations, and distributed singleflight mutex locks.
            </p>
          </a>

          <a
            href="http://localhost:8086"
            target="_blank"
            rel="noreferrer"
            className="group block p-3.5 bg-zinc-900/30 border border-zinc-800/70 hover:border-zinc-700/80 rounded-xl transition"
          >
            <div className="flex items-center justify-between mb-1">
              <span className="text-xs font-medium text-zinc-200 group-hover:text-white transition flex items-center gap-1.5">
                Kafka UI
                <ExternalLink className="w-3 h-3 text-zinc-500" />
              </span>
              <span className="text-[10px] font-mono text-zinc-500">:8086</span>
            </div>
            <p className="text-[11px] text-zinc-400 leading-relaxed">
              Brokers, consumer groups, partitions, and agent-run-results-v1 events.
            </p>
          </a>

          <a
            href="http://localhost:8087"
            target="_blank"
            rel="noreferrer"
            className="group block p-3.5 bg-zinc-900/30 border border-zinc-800/70 hover:border-zinc-700/80 rounded-xl transition"
          >
            <div className="flex items-center justify-between mb-1">
              <span className="text-xs font-medium text-zinc-200 group-hover:text-white transition flex items-center gap-1.5">
                DynamoDB Admin
                <ExternalLink className="w-3.5 h-3.5 text-zinc-500" />
              </span>
              <span className="text-[10px] font-mono text-zinc-500">:8087</span>
            </div>
            <p className="text-[11px] text-zinc-400 leading-relaxed">
              Single-Table entities, PK/SK partition layouts, and security credential store.
            </p>
          </a>
        </div>
      </div>

      {/* Cluster Nodes Grid */}
      <div className="space-y-2">
        <span className="text-[11px] font-medium text-zinc-500 uppercase tracking-wider flex items-center gap-1.5">
          <Server className="w-3 h-3 text-zinc-400" />
          Active Container Fleet (8 Nodes)
        </span>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
          {clusterNodes.map((node, idx) => (
            <Card key={idx} className="p-3.5 flex flex-col justify-between space-y-3">
              <div>
                <div className="flex items-center justify-between mb-1">
                  <span className="text-[10px] font-mono uppercase text-zinc-500">{node.type}</span>
                  <span className="flex items-center gap-1 text-[10px] text-emerald-400">
                    <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
                    <span>{node.status}</span>
                  </span>
                </div>
                <h4 className="text-xs font-semibold text-zinc-100 font-mono">{node.name}</h4>
                <p className="text-[11px] text-zinc-400 mt-0.5">{node.role}</p>
              </div>

              <div className="pt-2 border-t border-zinc-800/60 text-[10px] font-mono flex items-center justify-between text-zinc-500">
                <span>{node.tech.split(' ')[0]}</span>
                <span className="text-zinc-400">{node.ports}</span>
              </div>
            </Card>
          ))}
        </div>
      </div>
    </div>
  );
};
