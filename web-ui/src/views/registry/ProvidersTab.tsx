import React, { useState } from 'react';
import { Activity } from 'lucide-react';
import { GLOBAL_MODEL_PROVIDERS } from '../../api/agents';
import { ModelProviderConfig } from '../../api/types';
import { ApiClient } from '../../api/client';
import { useToast } from '../../components/Toast';
import { Badge } from '../../components/ui/Badge';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';

export const ProvidersTab: React.FC = () => {
  const { toast } = useToast();
  const [providers, setProviders] = useState<ModelProviderConfig[]>(GLOBAL_MODEL_PROVIDERS);
  const [probingProvider, setProbingProvider] = useState<string | null>(null);

  const handleTestProvider = async (provider: ModelProviderConfig) => {
    setProbingProvider(provider.id);
    try {
      const res = await ApiClient.testModelProvider(provider.id, {
        apiKey: provider.apiKey,
        baseUrl: provider.baseUrl,
      });
      setProviders((prev) =>
        prev.map((p) => (p.id === provider.id ? { ...p, latencyMs: res.latencyMs, status: 'online' } : p))
      );
      toast({
        type: 'success',
        title: `${provider.name} Connected`,
        description: `API latency probed at ${res.latencyMs}ms.`,
      });
    } catch {
      toast({ type: 'error', title: 'Connection Failed', description: `Unable to connect to ${provider.name}.` });
    } finally {
      setProbingProvider(null);
    }
  };

  return (
    <div className="space-y-6">
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
        {providers.map((prov) => {
          const isProbing = probingProvider === prov.id;
          return (
            <Card
              key={prov.id}
              className="space-y-4 flex flex-col justify-between"
            >
              <div className="space-y-3">
                <div className="flex items-start justify-between">
                  <div>
                    <div className="flex items-center gap-2">
                      <h3 className="font-semibold text-sm text-white">{prov.name}</h3>
                      {prov.isConfigured ? (
                        <Badge variant="success" size="xs">
                          Configured
                        </Badge>
                      ) : (
                        <Badge variant="default" size="xs">
                          Setup Needed
                        </Badge>
                      )}
                    </div>
                    <p className="text-xs text-slate-400 mt-1">{prov.description}</p>
                  </div>
                </div>

                <div className="space-y-1 text-xs font-mono text-slate-300 bg-slate-950 p-2.5 rounded-lg border border-slate-800">
                  {prov.apiKey && (
                    <div className="flex items-center justify-between text-[11px]">
                      <span className="text-slate-500">API Key:</span>
                      <span className="text-slate-300">{prov.apiKey}</span>
                    </div>
                  )}
                  {prov.baseUrl && (
                    <div className="flex items-center justify-between text-[11px]">
                      <span className="text-slate-500">Base URL:</span>
                      <span className="text-slate-300 truncate max-w-[170px]">{prov.baseUrl}</span>
                    </div>
                  )}
                  {prov.region && (
                    <div className="flex items-center justify-between text-[11px]">
                      <span className="text-slate-500">Region:</span>
                      <span className="text-slate-300">{prov.region}</span>
                    </div>
                  )}
                  <div className="flex items-center justify-between text-[11px] pt-1 border-t border-slate-800">
                    <span className="text-slate-500">Models:</span>
                    <span className="text-emerald-400 font-semibold">{prov.models.length} registered</span>
                  </div>
                </div>

                {/* Available Models preview */}
                <div className="space-y-1">
                  <span className="text-[10px] font-mono uppercase text-slate-500">Available Models</span>
                  <div className="flex flex-wrap gap-1">
                    {prov.models.slice(0, 3).map((m) => (
                      <Badge key={m.id} variant="default" size="xs">
                        {m.id}
                      </Badge>
                    ))}
                    {prov.models.length > 3 && (
                      <span className="text-[10px] font-mono px-1.5 py-0.5 text-slate-500">
                        +{prov.models.length - 3} more
                      </span>
                    )}
                  </div>
                </div>
              </div>

              <div className="pt-3 border-t border-slate-800/80 flex items-center justify-between">
                <span className="text-xs font-mono text-slate-400 flex items-center gap-1.5">
                  <span className="w-2 h-2 rounded-full bg-emerald-400" />
                  {prov.latencyMs ? `${prov.latencyMs}ms latency` : 'Ready'}
                </span>

                <Button
                  variant="secondary"
                  size="xs"
                  loading={isProbing}
                  disabled={isProbing}
                  icon={!isProbing ? <Activity className="w-3 h-3 text-slate-400" /> : undefined}
                  onClick={() => handleTestProvider(prov)}
                >
                  {isProbing ? 'Pinging...' : 'Test Connection'}
                </Button>
              </div>
            </Card>
          );
        })}
      </div>
    </div>
  );
};
