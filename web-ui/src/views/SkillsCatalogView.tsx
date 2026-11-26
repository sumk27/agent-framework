import React, { useState, useEffect, useCallback, useMemo } from 'react';
import {
  BookOpen,
  Sparkles,
  Rocket,
  Search,
  Plus,
  Filter,
  Tag,
  Wrench,
  FileCode,
  Check,
  Copy,
  X,
  Code2,
  ArrowRight,
  ShieldCheck,
  RefreshCw,
  Terminal,
  Layers,
  Info,
} from 'lucide-react';
import { ApiClient } from '../api/client';
import { SkillDef, AgentCompilationOptions, ImportSkillRequest } from '../api/types';
import { UserProfile } from '../api/agents';
import { useToast } from '../components/Toast';
import { cn } from '../lib/utils';

interface SkillsCatalogViewProps {
  currentUser: UserProfile;
  onPromoteSuccess?: (compiledAgent: any) => void;
}

export const SkillsCatalogView: React.FC<SkillsCatalogViewProps> = ({
  currentUser,
  onPromoteSuccess,
}) => {
  const [skills, setSkills] = useState<SkillDef[]>([]);
  const [loading, setLoading] = useState<boolean>(true);
  const [searchQuery, setSearchQuery] = useState<string>('');
  const [selectedTag, setSelectedTag] = useState<string>('all');

  // Modals & Drawers state
  const [selectedSkill, setSelectedSkill] = useState<SkillDef | null>(null);
  const [rawMarkdown, setRawMarkdown] = useState<string | null>(null);
  const [loadingRaw, setLoadingRaw] = useState<boolean>(false);
  const [copiedRaw, setCopiedRaw] = useState<boolean>(false);
  const [activePlaybookTab, setActivePlaybookTab] = useState<'instructions' | 'raw' | 'details'>('instructions');

  // Import Modal
  const [isImportModalOpen, setIsImportModalOpen] = useState<boolean>(false);
  const [importContent, setImportContent] = useState<string>('');
  const [importPluginName, setImportPluginName] = useState<string>('');
  const [importing, setImporting] = useState<boolean>(false);

  // Promote Modal
  const [promoteSkill, setPromoteSkill] = useState<SkillDef | null>(null);
  const [promoting, setPromoting] = useState<boolean>(false);
  const [promoteForm, setPromoteForm] = useState({
    agentName: '',
    environment: 'prod',
    ownerGroup: 'platform-engineers',
    modelProvider: 'openai',
    modelName: 'gpt-4o-mini',
    executionMode: 'tool_calling',
    temperature: 0.1,
    maxTokens: 2000,
    triggerType: 'none',
    queueUrl: '',
  });

  const { toast } = useToast();

  const loadSkills = useCallback(async () => {
    setLoading(true);
    try {
      const data = await ApiClient.listSkills(searchQuery.trim() || undefined);
      setSkills(data);
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Failed to load skills',
        description: err.message || 'Unable to connect to skill registry',
      });
    } finally {
      setLoading(false);
    }
  }, [searchQuery, toast]);

  useEffect(() => {
    loadSkills();
  }, [loadSkills]);

  // Aggregate unique tags
  const allTags = useMemo(() => {
    const set = new Set<string>();
    skills.forEach((s) => (s.tags || []).forEach((t) => set.add(t)));
    return ['all', ...Array.from(set).sort()];
  }, [skills]);

  // Filter skills by selected tag
  const filteredSkills = useMemo(() => {
    if (selectedTag === 'all') return skills;
    return skills.filter((s) => (s.tags || []).includes(selectedTag));
  }, [skills, selectedTag]);

  // View playbook handler
  const handleViewPlaybook = async (skill: SkillDef) => {
    setSelectedSkill(skill);
    setActivePlaybookTab('instructions');
    setLoadingRaw(true);
    try {
      const raw = await ApiClient.getSkillRaw(skill.name);
      setRawMarkdown(raw);
    } catch {
      setRawMarkdown(skill.instructions || '');
    } finally {
      setLoadingRaw(false);
    }
  };

  // Open promote modal handler
  const handleOpenPromote = (skill: SkillDef) => {
    setPromoteSkill(skill);
    setPromoteForm({
      agentName: `${skill.name}-agent`,
      environment: 'prod',
      ownerGroup: currentUser.groups[0] || 'platform-engineers',
      modelProvider: 'openai',
      modelName: 'gpt-4o-mini',
      executionMode: 'tool_calling',
      temperature: 0.1,
      maxTokens: 2000,
      triggerType: skill.triggers && skill.triggers.length > 0 ? 'sqs' : 'none',
      queueUrl: '',
    });
  };

  // Execute promote
  const handleExecutePromote = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!promoteSkill) return;
    setPromoting(true);

    try {
      const options: AgentCompilationOptions = {
        environment: promoteForm.environment,
        ownerGroup: promoteForm.ownerGroup,
        modelProvider: promoteForm.modelProvider,
        modelName: promoteForm.modelName,
        temperature: Number(promoteForm.temperature),
        maxTokens: Number(promoteForm.maxTokens),
        executionMode: promoteForm.executionMode,
        additionalTriggers:
          promoteForm.triggerType === 'sqs' && promoteForm.queueUrl
            ? [
                {
                  type: 'sqs',
                  queueUrl: promoteForm.queueUrl,
                  enabled: true,
                  targetStepId: 'step_skill_execution',
                },
              ]
            : [],
      };

      const result = await ApiClient.promoteSkillToAgent(
        promoteSkill.name,
        currentUser.tenantId || 'default-tenant',
        options
      );

      toast({
        type: 'success',
        title: 'Skill Promoted to Autonomous Agent',
        description: `Agent '${result.metadata?.name || promoteForm.agentName}' successfully compiled and registered!`,
      });

      setPromoteSkill(null);
      if (onPromoteSuccess) {
        onPromoteSuccess(result);
      }
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Promotion Failed',
        description: err.message || 'Could not compile skill to agent',
      });
    } finally {
      setPromoting(false);
    }
  };

  // Execute Import
  const handleExecuteImport = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!importContent.trim()) {
      toast({
        type: 'error',
        title: 'Empty Content',
        description: 'Please paste valid SKILL.md contents.',
      });
      return;
    }

    setImporting(true);
    try {
      const req: ImportSkillRequest = {
        content: importContent,
        pluginName: importPluginName.trim() || undefined,
      };
      const imported = await ApiClient.importSkill(req);

      toast({
        type: 'success',
        title: 'Skill Imported Successfully',
        description: `Registered skill '${imported.name}' (v${imported.version}) with ${imported.tools.length} declared tools.`,
      });

      setIsImportModalOpen(false);
      setImportContent('');
      setImportPluginName('');
      loadSkills();
    } catch (err: any) {
      toast({
        type: 'error',
        title: 'Import Failed',
        description: err.message || 'Failed to parse open-standard SKILL.md',
      });
    } finally {
      setImporting(false);
    }
  };

  const handleCopyRaw = () => {
    if (rawMarkdown) {
      navigator.clipboard.writeText(rawMarkdown);
      setCopiedRaw(true);
      setTimeout(() => setCopiedRaw(false), 2000);
      toast({
        type: 'success',
        title: 'Copied to Clipboard',
        description: 'Raw SKILL.md copied.',
      });
    }
  };

  const loadExampleTemplate = () => {
    const template = `---
name: kubernetes-remediation
description: Autonomous diagnosis and remediation playbook for Kubernetes CrashLoopBackOff and OOMKilled pods.
version: 1.0.0
author: devops-core
tags:
  - devops
  - kubernetes
  - reliability
tools:
  - kubectl_get
  - kubectl_logs
  - kubectl_restart
model_class: FAST_CHEAP
---

# Kubernetes CrashLoop & OOM Remediation Playbook

When an alert triggers for an unhealthy pod:

1. **Diagnose Pod State**: Run \`kubectl_get\` to inspect pod status, exit codes, and restart count.
2. **Inspect Container Logs**: Run \`kubectl_logs\` with tail=100 and previous=true to capture stack trace.
3. **Classify Incident**:
   - Exit code 137: Out of Memory (OOMKilled). Check resource limits.
   - Exit code 1 / non-zero: Application panic or bad config.
4. **Remediate**: If transient deadlock, execute safe pod restart via \`kubectl_restart\`. If persistent, quarantine and notify on-call.
`;
    setImportContent(template);
  };

  return (
    <div className="space-y-6 max-w-7xl mx-auto">
      {/* Header & Concept Banner */}
      <div className="border border-zinc-800/80 bg-zinc-900/50 backdrop-blur rounded-xl p-5 shadow-xs">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div>
            <div className="flex items-center gap-2">
              <div className="w-8 h-8 rounded-lg bg-blue-500/10 border border-blue-500/20 flex items-center justify-center text-blue-400">
                <BookOpen className="w-4 h-4" />
              </div>
              <h1 className="text-lg font-semibold text-zinc-100 tracking-tight">
                Open Standard Skills & Plugins Catalog
              </h1>
              <span className="text-[10px] font-mono px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20">
                agentskills.io compatible
              </span>
            </div>
            <p className="text-xs text-zinc-400 mt-1 max-w-3xl">
              <strong>Skill vs. Agent Duality:</strong> Active agents stay generalist and dynamically discover playbooks
              on-demand via <code className="text-blue-400 font-mono">find_skills</code> and{' '}
              <code className="text-blue-400 font-mono">load_skill</code> (Mode 1), or any playbook can be compiled with
              1-click into an autonomous headless agent listening to SQS/Kafka triggers (Mode 2).
            </p>
          </div>

          <div className="flex items-center gap-2.5">
            <button
              onClick={loadSkills}
              disabled={loading}
              className="p-2 rounded-lg border border-zinc-800 text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/60 transition"
              title="Refresh Catalog"
            >
              <RefreshCw className={cn('w-4 h-4', loading && 'animate-spin')} />
            </button>
            <button
              onClick={() => setIsImportModalOpen(true)}
              className="flex items-center gap-2 px-3.5 py-2 rounded-lg bg-blue-600 hover:bg-blue-500 text-white text-xs font-medium transition shadow-sm hover:shadow"
            >
              <Plus className="w-4 h-4" />
              <span>Import SKILL.md</span>
            </button>
          </div>
        </div>

        {/* Search & Tag Filter Bar */}
        <div className="mt-5 pt-4 border-t border-zinc-800/60 flex flex-col sm:flex-row items-center justify-between gap-3">
          <div className="relative w-full sm:w-80">
            <Search className="w-3.5 h-3.5 absolute left-3 top-1/2 -translate-y-1/2 text-zinc-500" />
            <input
              type="text"
              placeholder="Search skills, tools, playbooks..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full bg-zinc-950 border border-zinc-800 rounded-lg pl-9 pr-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus:outline-none focus:border-blue-500 transition"
            />
          </div>

          <div className="flex items-center gap-1.5 overflow-x-auto w-full sm:w-auto pb-1 sm:pb-0">
            <span className="text-[11px] font-mono text-zinc-500 mr-1 flex items-center gap-1">
              <Filter className="w-3 h-3" /> Tags:
            </span>
            {allTags.map((tag) => (
              <button
                key={tag}
                onClick={() => setSelectedTag(tag)}
                className={cn(
                  'px-2.5 py-1 rounded-md text-[11px] font-medium transition capitalize whitespace-nowrap',
                  selectedTag === tag
                    ? 'bg-zinc-100 text-zinc-900 font-semibold'
                    : 'text-zinc-400 hover:text-zinc-200 hover:bg-zinc-800/50 bg-zinc-950/60 border border-zinc-800/60'
                )}
              >
                {tag}
              </button>
            ))}
          </div>
        </div>
      </div>

      {/* Skills Grid */}
      {loading && skills.length === 0 ? (
        <div className="py-20 text-center">
          <div className="w-8 h-8 rounded-full border-2 border-blue-500 border-t-transparent animate-spin mx-auto mb-3" />
          <p className="text-xs text-zinc-400 font-mono">Scanning skills registry and plugins...</p>
        </div>
      ) : filteredSkills.length === 0 ? (
        <div className="border border-zinc-800/80 rounded-xl bg-zinc-900/30 p-12 text-center">
          <FileCode className="w-8 h-8 text-zinc-600 mx-auto mb-3" />
          <h3 className="text-sm font-medium text-zinc-300">No skills matching criteria</h3>
          <p className="text-xs text-zinc-500 mt-1 max-w-sm mx-auto">
            Try adjusting your search query or tag filter, or import a new open-standard SKILL.md.
          </p>
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {filteredSkills.map((skill) => (
            <div
              key={skill.name}
              className="border border-zinc-800/80 hover:border-zinc-700 bg-zinc-900/40 rounded-xl p-4 flex flex-col justify-between transition group shadow-xs hover:shadow-md"
            >
              <div>
                {/* Top Row: Plugin Badge & Version */}
                <div className="flex items-center justify-between text-[11px] text-zinc-500 font-mono mb-2">
                  <div className="flex items-center gap-1.5">
                    {skill.pluginName ? (
                      <span className="px-1.5 py-0.5 rounded bg-purple-500/10 text-purple-400 border border-purple-500/20 text-[10px]">
                        📦 {skill.pluginName}
                      </span>
                    ) : (
                      <span className="px-1.5 py-0.5 rounded bg-zinc-800 text-zinc-400 text-[10px]">
                        Skill
                      </span>
                    )}
                    {skill.modelClass && (
                      <span className="px-1.5 py-0.5 rounded bg-blue-500/10 text-blue-400 border border-blue-500/20 text-[10px]">
                        {skill.modelClass}
                      </span>
                    )}
                  </div>
                  <span>v{skill.version}</span>
                </div>

                {/* Skill Name & Author */}
                <h3 className="text-sm font-semibold text-zinc-100 group-hover:text-blue-400 transition tracking-tight flex items-center justify-between">
                  <span>{skill.name}</span>
                </h3>
                {skill.author && (
                  <p className="text-[10px] text-zinc-500 font-mono mt-0.5">by {skill.author}</p>
                )}

                {/* Description */}
                <p className="text-xs text-zinc-400 mt-2 line-clamp-2 leading-relaxed">
                  {skill.description || 'No description provided.'}
                </p>

                {/* Declared Tools */}
                {skill.tools && skill.tools.length > 0 && (
                  <div className="mt-3">
                    <span className="text-[10px] uppercase font-mono text-zinc-500 flex items-center gap-1 mb-1">
                      <Wrench className="w-2.5 h-2.5" /> Tools ({skill.tools.length}):
                    </span>
                    <div className="flex flex-wrap gap-1">
                      {skill.tools.slice(0, 4).map((tool) => (
                        <span
                          key={tool}
                          className="px-1.5 py-0.5 rounded bg-zinc-800/80 text-zinc-300 font-mono text-[10px]"
                        >
                          {tool}
                        </span>
                      ))}
                      {skill.tools.length > 4 && (
                        <span className="px-1.5 py-0.5 rounded bg-zinc-800 text-zinc-400 font-mono text-[10px]">
                          +{skill.tools.length - 4}
                        </span>
                      )}
                    </div>
                  </div>
                )}

                {/* Tags */}
                {skill.tags && skill.tags.length > 0 && (
                  <div className="mt-3 flex flex-wrap gap-1">
                    {skill.tags.map((t) => (
                      <span
                        key={t}
                        className="px-1.5 py-0.5 rounded bg-zinc-950 text-zinc-400 font-mono text-[9px] border border-zinc-800/60"
                      >
                        #{t}
                      </span>
                    ))}
                  </div>
                )}
              </div>

              {/* Action Buttons */}
              <div className="mt-4 pt-3 border-t border-zinc-800/60 flex items-center gap-2">
                <button
                  onClick={() => handleViewPlaybook(skill)}
                  className="flex-1 flex items-center justify-center gap-1.5 px-2.5 py-1.5 rounded-lg border border-zinc-800 hover:border-zinc-700 bg-zinc-900 hover:bg-zinc-800 text-zinc-200 text-xs font-medium transition"
                >
                  <BookOpen className="w-3.5 h-3.5 text-blue-400" />
                  <span>Playbook</span>
                </button>
                <button
                  onClick={() => handleOpenPromote(skill)}
                  className="flex-1 flex items-center justify-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-emerald-600/90 hover:bg-emerald-500 text-white text-xs font-medium transition shadow-xs"
                >
                  <Rocket className="w-3.5 h-3.5" />
                  <span>Promote</span>
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {/* ========================================================================= */}
      {/* Playbook Drawer Modal */}
      {/* ========================================================================= */}
      {selectedSkill && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-xs flex items-center justify-center p-4">
          <div className="bg-zinc-900 border border-zinc-800 rounded-xl w-full max-w-4xl max-h-[85vh] flex flex-col shadow-2xl overflow-hidden">
            {/* Modal Header */}
            <div className="px-5 py-4 border-b border-zinc-800 flex items-center justify-between bg-zinc-950/60">
              <div className="flex items-center gap-3">
                <div className="w-8 h-8 rounded-lg bg-blue-500/10 border border-blue-500/20 flex items-center justify-center text-blue-400">
                  <BookOpen className="w-4 h-4" />
                </div>
                <div>
                  <div className="flex items-center gap-2">
                    <h2 className="text-sm font-semibold text-zinc-100">{selectedSkill.name}</h2>
                    <span className="text-[10px] font-mono px-2 py-0.5 rounded bg-zinc-800 text-zinc-300">
                      v{selectedSkill.version}
                    </span>
                  </div>
                  <p className="text-xs text-zinc-400 line-clamp-1">{selectedSkill.description}</p>
                </div>
              </div>

              <div className="flex items-center gap-2">
                <button
                  onClick={handleCopyRaw}
                  className="p-1.5 rounded-lg border border-zinc-800 hover:bg-zinc-800 text-zinc-400 hover:text-zinc-200 transition"
                  title="Copy Raw SKILL.md"
                >
                  {copiedRaw ? <Check className="w-4 h-4 text-emerald-400" /> : <Copy className="w-4 h-4" />}
                </button>
                <button
                  onClick={() => setSelectedSkill(null)}
                  className="p-1.5 rounded-lg border border-zinc-800 hover:bg-zinc-800 text-zinc-400 hover:text-zinc-200 transition"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>
            </div>

            {/* Sub-nav Tabs */}
            <div className="px-5 border-b border-zinc-800/80 bg-zinc-950/40 flex items-center gap-4 text-xs font-medium">
              <button
                onClick={() => setActivePlaybookTab('instructions')}
                className={cn(
                  'py-2.5 border-b-2 transition flex items-center gap-1.5',
                  activePlaybookTab === 'instructions'
                    ? 'border-blue-500 text-blue-400'
                    : 'border-transparent text-zinc-400 hover:text-zinc-200'
                )}
              >
                <FileCode className="w-3.5 h-3.5" />
                <span>Playbook Instructions</span>
              </button>
              <button
                onClick={() => setActivePlaybookTab('raw')}
                className={cn(
                  'py-2.5 border-b-2 transition flex items-center gap-1.5',
                  activePlaybookTab === 'raw'
                    ? 'border-blue-500 text-blue-400'
                    : 'border-transparent text-zinc-400 hover:text-zinc-200'
                )}
              >
                <Code2 className="w-3.5 h-3.5" />
                <span>Raw Open-Standard (SKILL.md)</span>
              </button>
              <button
                onClick={() => setActivePlaybookTab('details')}
                className={cn(
                  'py-2.5 border-b-2 transition flex items-center gap-1.5',
                  activePlaybookTab === 'details'
                    ? 'border-blue-500 text-blue-400'
                    : 'border-transparent text-zinc-400 hover:text-zinc-200'
                )}
              >
                <Layers className="w-3.5 h-3.5" />
                <span>Tools, Scripts & Parameters</span>
              </button>
            </div>

            {/* Content Area */}
            <div className="flex-1 overflow-y-auto p-5 font-mono text-xs text-zinc-300 leading-relaxed bg-zinc-950">
              {loadingRaw ? (
                <div className="py-12 text-center text-zinc-500">Loading playbook...</div>
              ) : activePlaybookTab === 'instructions' ? (
                <div className="prose prose-invert max-w-none font-sans text-xs whitespace-pre-wrap">
                  {selectedSkill.instructions || 'No instructions provided.'}
                </div>
              ) : activePlaybookTab === 'raw' ? (
                <pre className="p-4 rounded-lg bg-zinc-900 border border-zinc-800 text-zinc-300 text-[11px] overflow-x-auto">
                  {rawMarkdown || 'No raw markdown available'}
                </pre>
              ) : (
                <div className="space-y-4 font-sans text-xs">
                  <div>
                    <h4 className="font-semibold text-zinc-200 mb-1">Declared Required Tools</h4>
                    <div className="flex flex-wrap gap-1.5">
                      {selectedSkill.tools.map((t) => (
                        <span key={t} className="px-2 py-1 rounded bg-zinc-900 border border-zinc-800 font-mono text-blue-400">
                          {t}
                        </span>
                      ))}
                    </div>
                  </div>

                  {selectedSkill.scripts && Object.keys(selectedSkill.scripts).length > 0 && (
                    <div>
                      <h4 className="font-semibold text-zinc-200 mb-1">Bundled Helper Scripts</h4>
                      <div className="space-y-2">
                        {Object.entries(selectedSkill.scripts).map(([path, content]) => (
                          <div key={path} className="border border-zinc-800 rounded-lg p-2.5 bg-zinc-900/50">
                            <span className="font-mono text-xs text-amber-400 font-medium">{path}</span>
                            <pre className="mt-1 font-mono text-[10px] text-zinc-400 max-h-32 overflow-y-auto">
                              {content}
                            </pre>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}

                  {selectedSkill.references && Object.keys(selectedSkill.references).length > 0 && (
                    <div>
                      <h4 className="font-semibold text-zinc-200 mb-1">Domain References</h4>
                      <div className="space-y-2">
                        {Object.entries(selectedSkill.references).map(([path, content]) => (
                          <div key={path} className="border border-zinc-800 rounded-lg p-2.5 bg-zinc-900/50">
                            <span className="font-mono text-xs text-emerald-400 font-medium">{path}</span>
                            <pre className="mt-1 font-mono text-[10px] text-zinc-400 max-h-32 overflow-y-auto">
                              {content}
                            </pre>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}
                </div>
              )}
            </div>

            {/* Modal Footer */}
            <div className="px-5 py-3 border-t border-zinc-800 bg-zinc-950/60 flex items-center justify-between">
              <span className="text-[11px] text-zinc-500 font-mono">
                Declared Tools: {selectedSkill.tools.length} &middot; Author: {selectedSkill.author || 'system'}
              </span>
              <div className="flex items-center gap-2">
                <button
                  onClick={() => setSelectedSkill(null)}
                  className="px-3 py-1.5 rounded-lg border border-zinc-800 text-zinc-400 hover:text-zinc-200 text-xs transition"
                >
                  Close
                </button>
                <button
                  onClick={() => {
                    const sk = selectedSkill;
                    setSelectedSkill(null);
                    handleOpenPromote(sk);
                  }}
                  className="flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-medium transition"
                >
                  <Rocket className="w-3.5 h-3.5" />
                  <span>Promote to Agent</span>
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* ========================================================================= */}
      {/* Promote to Autonomous Agent Modal */}
      {/* ========================================================================= */}
      {promoteSkill && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-xs flex items-center justify-center p-4">
          <div className="bg-zinc-900 border border-zinc-800 rounded-xl w-full max-w-xl shadow-2xl overflow-hidden">
            <form onSubmit={handleExecutePromote}>
              <div className="px-5 py-4 border-b border-zinc-800 flex items-center justify-between bg-zinc-950/60">
                <div className="flex items-center gap-2.5">
                  <div className="w-7 h-7 rounded-lg bg-emerald-500/10 border border-emerald-500/20 flex items-center justify-center text-emerald-400">
                    <Rocket className="w-4 h-4" />
                  </div>
                  <div>
                    <h2 className="text-sm font-semibold text-zinc-100">Promote Skill to Autonomous Agent</h2>
                    <p className="text-xs text-zinc-400">
                      Compiling <code className="text-emerald-400 font-mono">{promoteSkill.name}</code> into standalone AgentSpec
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => setPromoteSkill(null)}
                  className="p-1 rounded-lg border border-zinc-800 text-zinc-400 hover:text-zinc-200"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>

              <div className="p-5 space-y-4 text-xs">
                <div>
                  <label className="block text-zinc-300 font-medium mb-1">Target Agent Name</label>
                  <input
                    type="text"
                    required
                    value={promoteForm.agentName}
                    onChange={(e) => setPromoteForm({ ...promoteForm, agentName: e.target.value })}
                    className="w-full bg-zinc-950 border border-zinc-800 rounded-lg px-3 py-1.5 text-zinc-200 font-mono focus:outline-none focus:border-emerald-500"
                  />
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block text-zinc-300 font-medium mb-1">Environment</label>
                    <select
                      value={promoteForm.environment}
                      onChange={(e) => setPromoteForm({ ...promoteForm, environment: e.target.value })}
                      className="w-full bg-zinc-950 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-zinc-200 focus:outline-none focus:border-emerald-500"
                    >
                      <option value="prod">Production (prod)</option>
                      <option value="staging">Staging</option>
                      <option value="dev">Development</option>
                    </select>
                  </div>
                  <div>
                    <label className="block text-zinc-300 font-medium mb-1">Execution Mode</label>
                    <select
                      value={promoteForm.executionMode}
                      onChange={(e) => setPromoteForm({ ...promoteForm, executionMode: e.target.value })}
                      className="w-full bg-zinc-950 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-zinc-200 focus:outline-none focus:border-emerald-500"
                    >
                      <option value="tool_calling">Tool Calling (Dynamic ReAct)</option>
                      <option value="pipeline">Sequential Pipeline</option>
                    </select>
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block text-zinc-300 font-medium mb-1">Model Provider</label>
                    <select
                      value={promoteForm.modelProvider}
                      onChange={(e) => setPromoteForm({ ...promoteForm, modelProvider: e.target.value })}
                      className="w-full bg-zinc-950 border border-zinc-800 rounded-lg px-2.5 py-1.5 text-zinc-200 focus:outline-none focus:border-emerald-500"
                    >
                      <option value="openai">OpenAI</option>
                      <option value="anthropic">Anthropic</option>
                      <option value="gemini">Google Gemini</option>
                    </select>
                  </div>
                  <div>
                    <label className="block text-zinc-300 font-medium mb-1">Model Name</label>
                    <input
                      type="text"
                      value={promoteForm.modelName}
                      onChange={(e) => setPromoteForm({ ...promoteForm, modelName: e.target.value })}
                      className="w-full bg-zinc-950 border border-zinc-800 rounded-lg px-3 py-1.5 text-zinc-200 font-mono focus:outline-none focus:border-emerald-500"
                    />
                  </div>
                </div>

                {/* Ingress Trigger Binding */}
                <div className="p-3 border border-zinc-800 rounded-lg bg-zinc-950/60 space-y-2">
                  <label className="block text-zinc-200 font-medium">Continuous Ingress Trigger (Mode 2)</label>
                  <div className="flex gap-4">
                    <label className="flex items-center gap-1.5 text-zinc-400 cursor-pointer">
                      <input
                        type="radio"
                        name="triggerType"
                        value="none"
                        checked={promoteForm.triggerType === 'none'}
                        onChange={() => setPromoteForm({ ...promoteForm, triggerType: 'none' })}
                      />
                      <span>Manual / API Only</span>
                    </label>
                    <label className="flex items-center gap-1.5 text-zinc-400 cursor-pointer">
                      <input
                        type="radio"
                        name="triggerType"
                        value="sqs"
                        checked={promoteForm.triggerType === 'sqs'}
                        onChange={() => setPromoteForm({ ...promoteForm, triggerType: 'sqs' })}
                      />
                      <span>AWS SQS Poller</span>
                    </label>
                  </div>

                  {promoteForm.triggerType === 'sqs' && (
                    <div className="pt-2">
                      <label className="block text-zinc-400 text-[11px] mb-1">SQS Queue URL or Name</label>
                      <input
                        type="text"
                        placeholder="https://sqs.us-east-1.amazonaws.com/123456789/alerts-queue"
                        value={promoteForm.queueUrl}
                        onChange={(e) => setPromoteForm({ ...promoteForm, queueUrl: e.target.value })}
                        className="w-full bg-zinc-900 border border-zinc-800 rounded px-2.5 py-1 text-zinc-200 font-mono text-xs focus:outline-none focus:border-emerald-500"
                      />
                    </div>
                  )}
                </div>
              </div>

              <div className="px-5 py-3 border-t border-zinc-800 bg-zinc-950/60 flex items-center justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setPromoteSkill(null)}
                  className="px-3 py-1.5 rounded-lg border border-zinc-800 text-zinc-400 hover:text-zinc-200 text-xs transition"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={promoting}
                  className="flex items-center gap-1.5 px-4 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-medium transition disabled:opacity-50"
                >
                  {promoting ? (
                    <>
                      <RefreshCw className="w-3.5 h-3.5 animate-spin" />
                      <span>Compiling...</span>
                    </>
                  ) : (
                    <>
                      <Rocket className="w-3.5 h-3.5" />
                      <span>Compile & Deploy Agent</span>
                    </>
                  )}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* ========================================================================= */}
      {/* Import Open-Standard SKILL.md Modal */}
      {/* ========================================================================= */}
      {isImportModalOpen && (
        <div className="fixed inset-0 z-50 bg-black/80 backdrop-blur-xs flex items-center justify-center p-4">
          <div className="bg-zinc-900 border border-zinc-800 rounded-xl w-full max-w-3xl shadow-2xl overflow-hidden flex flex-col max-h-[85vh]">
            <form onSubmit={handleExecuteImport} className="flex flex-col flex-1 overflow-hidden">
              <div className="px-5 py-4 border-b border-zinc-800 flex items-center justify-between bg-zinc-950/60">
                <div className="flex items-center gap-2.5">
                  <div className="w-7 h-7 rounded-lg bg-blue-500/10 border border-blue-500/20 flex items-center justify-center text-blue-400">
                    <Plus className="w-4 h-4" />
                  </div>
                  <div>
                    <h2 className="text-sm font-semibold text-zinc-100">Import Open-Standard Skill</h2>
                    <p className="text-xs text-zinc-400">
                      Compatible with Claude Code, agentskills.io, and Gemini Antigravity specifications.
                    </p>
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => setIsImportModalOpen(false)}
                  className="p-1 rounded-lg border border-zinc-800 text-zinc-400 hover:text-zinc-200"
                >
                  <X className="w-4 h-4" />
                </button>
              </div>

              <div className="p-5 space-y-3 flex-1 overflow-y-auto text-xs">
                <div className="flex items-center justify-between">
                  <label className="text-zinc-300 font-medium">SKILL.md Source (YAML Frontmatter + Markdown)</label>
                  <button
                    type="button"
                    onClick={loadExampleTemplate}
                    className="text-blue-400 hover:text-blue-300 text-[11px] underline"
                  >
                    Load Sample Playbook
                  </button>
                </div>

                <textarea
                  rows={14}
                  required
                  placeholder={`---\nname: my-skill\ndescription: What this skill accomplishes\ntools:\n  - my_tool\n---\n\n# Playbook Instructions...`}
                  value={importContent}
                  onChange={(e) => setImportContent(e.target.value)}
                  className="w-full bg-zinc-950 border border-zinc-800 rounded-lg p-3 text-zinc-200 font-mono text-xs focus:outline-none focus:border-blue-500 leading-relaxed resize-none"
                />

                <div>
                  <label className="block text-zinc-400 text-[11px] mb-1">
                    Plugin / Namespace (Optional)
                  </label>
                  <input
                    type="text"
                    placeholder="e.g. devops-pack, security-bundle"
                    value={importPluginName}
                    onChange={(e) => setImportPluginName(e.target.value)}
                    className="w-full bg-zinc-950 border border-zinc-800 rounded-lg px-3 py-1.5 text-zinc-200 font-mono focus:outline-none focus:border-blue-500"
                  />
                </div>
              </div>

              <div className="px-5 py-3 border-t border-zinc-800 bg-zinc-950/60 flex items-center justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setIsImportModalOpen(false)}
                  className="px-3 py-1.5 rounded-lg border border-zinc-800 text-zinc-400 hover:text-zinc-200 text-xs transition"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={importing}
                  className="flex items-center gap-1.5 px-4 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-500 text-white text-xs font-medium transition disabled:opacity-50"
                >
                  {importing ? (
                    <>
                      <RefreshCw className="w-3.5 h-3.5 animate-spin" />
                      <span>Parsing & Registering...</span>
                    </>
                  ) : (
                    <>
                      <Plus className="w-3.5 h-3.5" />
                      <span>Register Skill</span>
                    </>
                  )}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
