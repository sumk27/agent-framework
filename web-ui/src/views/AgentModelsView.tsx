import React, { useState } from 'react';
import {
  Cpu,
  Sparkles,
  Zap,
  Sliders,
  CheckCircle2,
  Save,
  Lock,
  Layers,
  Activity,
} from 'lucide-react';
import {
  AgentDefinition,
  UserProfile,
  GLOBAL_MODEL_PROVIDERS,
  syncAgentYamlFromVisual,
} from '../api/agents';
import { ModelProviderId, AgentModelClassConfig } from '../api/types';
import { ApiClient } from '../api/client';
import { useToast } from '../components/Toast';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { cn } from '../lib/utils';

interface AgentModelsViewProps {
  agent: AgentDefinition;
  currentUser: UserProfile;
  isEditable: boolean;
  onUpdateAgent: (updated: AgentDefinition) => void;
}

export const AgentModelsView: React.FC<AgentModelsViewProps> = ({
  agent,
  currentUser: _currentUser,
  isEditable,
  onUpdateAgent,
}) => {
  const { toast } = useToast();
  const [modelConfigs, setModelConfigs] = useState(agent.modelConfigs);
  const [selectedClass, setSelectedClass] = useState<'FAST_CHEAP' | 'REASONING_HEAVY'>('REASONING_HEAVY');
  const [testingLatency, setTestingLatency] = useState(false);
  const [latencyResult, setLatencyResult] = useState<{ provider: string; ms: number } | null>(null);

  const currentClassConfig = modelConfigs[selectedClass] || {
    provider: 'openai',
    modelName: 'gpt-4o-mini',
    temperature: 0.1,
  };

  const currentProvider = GLOBAL_MODEL_PROVIDERS.find((p) => p.id === currentClassConfig.provider) || GLOBAL_MODEL_PROVIDERS[0];

  const handleProviderChange = (providerId: ModelProviderId) => {
    if (!isEditable) return;
    const provider = GLOBAL_MODEL_PROVIDERS.find((p) => p.id === providerId);
    const defaultModel = provider?.models[0]?.id || 'gpt-4o';
    const updated: AgentModelClassConfig = {
      ...currentClassConfig,
      provider: providerId,
      modelName: defaultModel,
    };
    const newConfigs = { ...modelConfigs, [selectedClass]: updated };
    setModelConfigs(newConfigs);
  };

  const handleModelChange = (modelName: string) => {
    if (!isEditable) return;
    const updated: AgentModelClassConfig = {
      ...currentClassConfig,
      modelName,
    };
    const newConfigs = { ...modelConfigs, [selectedClass]: updated };
    setModelConfigs(newConfigs);
  };

  const handleParamChange = (field: keyof AgentModelClassConfig, value: number | string | undefined) => {
    if (!isEditable) return;
    const updated = {
      ...currentClassConfig,
      [field]: value,
    };
    const newConfigs = { ...modelConfigs, [selectedClass]: updated };
    setModelConfigs(newConfigs);
  };

  const handleTestConnection = async () => {
    setTestingLatency(true);
    setLatencyResult(null);
    try {
      const res = await ApiClient.testModelProvider(currentClassConfig.provider, {
        apiKey: currentProvider.apiKey,
        baseUrl: currentProvider.baseUrl,
      });
      setLatencyResult({ provider: currentProvider.name, ms: res.latencyMs });
      toast({
        type: 'success',
        title: 'Provider Connected',
        description: `${currentProvider.name} responded in ${res.latencyMs}ms.`,
      });
    } catch {
      toast({
        type: 'error',
        title: 'Connection Failed',
        description: `Could not reach ${currentProvider.name}.`,
      });
    } finally {
      setTestingLatency(false);
    }
  };

  const handleSaveModelConfig = () => {
    if (!isEditable) {
      toast({ type: 'error', title: 'Permission Denied', description: 'Read-only access.' });
      return;
    }
    const updatedAgent: AgentDefinition = {
      ...agent,
      modelConfigs,
      modelClasses: {
        fastCheap: modelConfigs.FAST_CHEAP?.modelName || agent.modelClasses.fastCheap,
        reasoningHeavy: modelConfigs.REASONING_HEAVY?.modelName || agent.modelClasses.reasoningHeavy,
      },
    };
    updatedAgent.yamlContent = syncAgentYamlFromVisual(updatedAgent);
    onUpdateAgent(updatedAgent);
    toast({
      type: 'success',
      title: 'Models Updated',
      description: 'Model classes and hyperparameters saved and synced to specification.',
    });
  };

  return (
    <div className="space-y-6">
      {/* Top Banner if Read-Only */}
      {!isEditable && (
        <div className="p-3 bg-amber-500/10 border border-amber-500/20 rounded-xl flex items-center gap-2.5 text-xs text-amber-300">
          <Lock className="w-4 h-4 text-amber-400 shrink-0" />
          <span>You have Viewer access. Model provider switches and hyperparameter tuning are locked.</span>
        </div>
      )}

      {/* Model Class Selector Tabs */}
      <div className="flex items-center justify-between border-b border-slate-800 pb-3">
        <div className="flex items-center gap-2">
          <button
            onClick={() => setSelectedClass('REASONING_HEAVY')}
            className={cn(
              'flex items-center gap-2 px-3.5 py-1.5 rounded-lg text-xs font-medium transition-colors',
              selectedClass === 'REASONING_HEAVY'
                ? 'bg-purple-500/20 text-purple-300 border border-purple-500/30'
                : 'text-slate-400 hover:text-white bg-slate-900 border border-slate-800'
            )}
          >
            <Sparkles className="w-3.5 h-3.5 text-purple-400" />
            <span>REASONING_HEAVY Tier</span>
            <Badge variant="purple" size="xs">
              {modelConfigs.REASONING_HEAVY?.modelName || 'claude-3-7-sonnet'}
            </Badge>
          </button>

          <button
            onClick={() => setSelectedClass('FAST_CHEAP')}
            className={cn(
              'flex items-center gap-2 px-3.5 py-1.5 rounded-lg text-xs font-medium transition-colors',
              selectedClass === 'FAST_CHEAP'
                ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/30'
                : 'text-slate-400 hover:text-white bg-slate-900 border border-slate-800'
            )}
          >
            <Zap className="w-3.5 h-3.5 text-emerald-400" />
            <span>FAST_CHEAP Tier</span>
            <Badge variant="success" size="xs">
              {modelConfigs.FAST_CHEAP?.modelName || 'gpt-4o-mini'}
            </Badge>
          </button>
        </div>

        {isEditable && (
          <Button
            variant="primary"
            size="sm"
            icon={<Save className="w-3.5 h-3.5" />}
            onClick={handleSaveModelConfig}
          >
            Save & Sync Spec
          </Button>
        )}
      </div>

      {/* Main Configuration Grid */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        {/* Left: Provider & Model Selection */}
        <div className="lg:col-span-2 space-y-6">
          {/* Provider Selection */}
          <Card className="space-y-4">
            <div className="flex items-center justify-between">
              <div>
                <h3 className="text-sm font-semibold text-white flex items-center gap-2">
                  <Cpu className="w-4 h-4 text-emerald-400" />
                  Select Model Provider
                </h3>
                <p className="text-xs text-slate-400 mt-0.5">
                  Route {selectedClass} requests through any enterprise AI provider or self-hosted cluster.
                </p>
              </div>

              <Button
                variant="secondary"
                size="xs"
                loading={testingLatency}
                disabled={testingLatency}
                icon={!testingLatency ? <Activity className="w-3 h-3 text-slate-400" /> : undefined}
                onClick={handleTestConnection}
              >
                {testingLatency ? 'Pinging...' : 'Test Latency'}
              </Button>
            </div>

            {latencyResult && (
              <div className="p-2.5 bg-emerald-500/10 border border-emerald-500/20 rounded-lg text-xs text-emerald-300 flex items-center justify-between">
                <span>{latencyResult.provider} Connection Active</span>
                <span className="font-mono text-[11px] font-semibold">{latencyResult.ms} ms</span>
              </div>
            )}

            <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
              {GLOBAL_MODEL_PROVIDERS.map((prov) => {
                const isSelected = currentClassConfig.provider === prov.id;
                return (
                  <button
                    key={prov.id}
                    onClick={() => handleProviderChange(prov.id)}
                    disabled={!isEditable}
                    className={cn(
                      'p-3 rounded-xl border text-left transition flex flex-col justify-between',
                      isSelected
                        ? 'border-emerald-500/50 bg-emerald-500/10 text-white'
                        : 'border-slate-800 bg-slate-950/40 text-slate-300 hover:border-slate-700'
                    )}
                  >
                    <div>
                      <div className="flex items-center justify-between mb-1">
                        <span className="font-medium text-xs">{prov.name}</span>
                        {isSelected && <CheckCircle2 className="w-3.5 h-3.5 text-emerald-400" />}
                      </div>
                      <p className="text-[10px] text-slate-400 line-clamp-2">{prov.description}</p>
                    </div>

                    <div className="mt-2.5 flex items-center justify-between text-[10px] font-mono text-slate-400 pt-1.5 border-t border-slate-800/80">
                      <span>{prov.models.length} models</span>
                      <span className="text-emerald-400 font-semibold">{prov.latencyMs ? `${prov.latencyMs}ms` : 'Ready'}</span>
                    </div>
                  </button>
                );
              })}
            </div>
          </Card>

          {/* Model Selection from chosen Provider */}
          <Card className="space-y-4">
            <h3 className="text-sm font-semibold text-white flex items-center gap-2">
              <Sparkles className="w-4 h-4 text-purple-400" />
              Available Models for {currentProvider.name}
            </h3>

            <div className="space-y-2">
              {currentProvider.models.map((mod) => {
                const isSelected = currentClassConfig.modelName === mod.id;
                return (
                  <div
                    key={mod.id}
                    onClick={() => isEditable && handleModelChange(mod.id)}
                    className={cn(
                      'p-3 rounded-xl border transition flex items-center justify-between cursor-pointer',
                      isSelected
                        ? 'border-emerald-500/50 bg-emerald-500/10'
                        : 'border-slate-800 bg-slate-950/40 hover:border-slate-700'
                    )}
                  >
                    <div className="space-y-0.5">
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-xs font-semibold text-white">{mod.name}</span>
                        <Badge variant="outline" size="xs">
                          {mod.id}
                        </Badge>
                        {mod.category === 'reasoning' && (
                          <Badge variant="purple" size="xs">
                            Reasoning
                          </Badge>
                        )}
                        {mod.category === 'fast' && (
                          <Badge variant="success" size="xs">
                            High Speed
                          </Badge>
                        )}
                      </div>
                      <p className="text-[11px] text-slate-400">
                        Context: <span className="text-slate-300 font-mono">{(mod.contextWindow / 1000).toFixed(0)}k tokens</span> &bull; Rate: <span className="text-slate-300">{mod.pricing}</span>
                      </p>
                    </div>

                    <div className="flex items-center gap-2">
                      {isSelected ? (
                        <div className="flex items-center gap-1 text-xs text-emerald-400 font-semibold font-mono">
                          <CheckCircle2 className="w-4 h-4" />
                          <span>Active</span>
                        </div>
                      ) : (
                        <span className="text-xs text-slate-500 hover:text-slate-300">Select</span>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          </Card>
        </div>

        {/* Right: Hyperparameters & Reasoning Budgets */}
        <div className="space-y-6">
          <Card className="space-y-4">
            <h3 className="text-sm font-semibold text-white flex items-center gap-2">
              <Sliders className="w-4 h-4 text-emerald-400" />
              Inference Hyperparameters
            </h3>

            {/* Temperature */}
            <div className="space-y-2">
              <div className="flex justify-between items-center text-xs">
                <span className="text-slate-300 font-medium">Temperature</span>
                <span className="font-mono text-emerald-400 font-semibold">{currentClassConfig.temperature}</span>
              </div>
              <input
                type="range"
                min="0"
                max="1.5"
                step="0.05"
                value={currentClassConfig.temperature}
                disabled={!isEditable}
                onChange={(e) => handleParamChange('temperature', parseFloat(e.target.value))}
                className="w-full accent-emerald-500 h-1.5 bg-slate-800 rounded-lg cursor-pointer"
              />
              <div className="flex justify-between text-[10px] text-slate-500 font-mono">
                <span>0.0 (Deterministic)</span>
                <span>0.2 (Code/Triage)</span>
                <span>1.0 (Creative)</span>
              </div>
            </div>

            {/* Reasoning Budget (if reasoning model) */}
            <div className="space-y-2 pt-2 border-t border-slate-800">
              <div className="flex justify-between items-center text-xs">
                <span className="text-slate-300 font-medium">Thinking / Reasoning Budget</span>
                <span className="font-mono text-purple-400 font-semibold">
                  {currentClassConfig.reasoningBudget ? `${currentClassConfig.reasoningBudget} tokens` : 'Disabled'}
                </span>
              </div>
              <input
                type="range"
                min="0"
                max="16000"
                step="500"
                value={currentClassConfig.reasoningBudget || 0}
                disabled={!isEditable}
                onChange={(e) => handleParamChange('reasoningBudget', parseInt(e.target.value) || undefined)}
                className="w-full accent-purple-500 h-1.5 bg-slate-800 rounded-lg cursor-pointer"
              />
              <p className="text-[10px] text-slate-400">
                Allocates internal token scratchpad for deep chain-of-thought before finalizing tool actions.
              </p>
            </div>

            {/* Max Output Tokens */}
            <div className="space-y-2 pt-2 border-t border-slate-800">
              <div className="flex justify-between items-center text-xs">
                <span className="text-slate-300 font-medium">Max Output Tokens</span>
                <span className="font-mono text-slate-300">{currentClassConfig.maxTokens || 4096}</span>
              </div>
              <input
                type="number"
                min="512"
                max="32000"
                step="512"
                value={currentClassConfig.maxTokens || 4096}
                disabled={!isEditable}
                onChange={(e) => handleParamChange('maxTokens', parseInt(e.target.value) || 4096)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg px-2.5 py-1.5 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
              />
            </div>

            {/* Fallback Model */}
            <div className="space-y-2 pt-2 border-t border-slate-800">
              <label className="text-xs text-slate-300 font-medium block">Automatic Fallback Model</label>
              <select
                value={currentClassConfig.fallbackModel || ''}
                disabled={!isEditable}
                onChange={(e) => handleParamChange('fallbackModel', e.target.value || undefined)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg px-2.5 py-1.5 text-xs font-mono text-white focus:outline-none focus:border-emerald-500"
              >
                <option value="">No Fallback (Fail on error)</option>
                <option value="gemini-2.5-flash">Google Gemini 2.5 Flash</option>
                <option value="gpt-4o-mini">OpenAI GPT-4o Mini</option>
                <option value="claude-3-5-haiku">Anthropic Claude 3.5 Haiku</option>
                <option value="deepseek-r1:70b">Local DeepSeek-R1 (Ollama)</option>
              </select>
              <p className="text-[10px] text-slate-500">
                Switches seamlessly if provider experiences rate limits, outages, or circuit-breaker trips.
              </p>
            </div>
          </Card>

          {/* Multi-Step Pipeline Routing */}
          <Card className="space-y-3">
            <h3 className="text-sm font-semibold text-white flex items-center gap-2">
              <Layers className="w-4 h-4 text-emerald-400" />
              Pipeline Step Binding
            </h3>
            <p className="text-xs text-slate-400">
              Each execution step in this agent binds to a designated model class:
            </p>

            <div className="space-y-2 font-mono text-xs">
              {(agent.steps || []).map((step) => (
                <div key={step.id} className="p-2.5 bg-slate-950 rounded-lg border border-slate-800 flex items-center justify-between">
                  <div>
                    <span className="text-slate-200 font-semibold">{step.id}</span>
                    <div className="text-[10px] text-slate-500 mt-0.5">
                      Tools: {step.tools.join(', ') || 'none'}
                    </div>
                  </div>
                  <Badge
                    variant={step.modelClass === 'REASONING_HEAVY' ? 'purple' : 'success'}
                    size="xs"
                  >
                    {step.modelClass}
                  </Badge>
                </div>
              ))}
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
};
