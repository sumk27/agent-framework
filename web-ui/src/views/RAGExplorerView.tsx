import React, { useState } from 'react';
import {
  Database,
  Search,
  UploadCloud,
  CheckCircle2,
  Sliders,
  Sparkles,
  FileText,
} from 'lucide-react';
import { useRAGSearch } from '../hooks/useRAGSearch';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { EmptyState } from '../components/ui/EmptyState';

export const RAGExplorerView: React.FC = () => {
  // Search state
  const [query, setQuery] = useState('European VAT calculation policy and refunds');
  const [topK, setTopK] = useState(5);
  const [isSystemAdmin, setIsSystemAdmin] = useState(true);

  // Ingestion state
  const [pipelineId, setPipelineId] = useState('support-knowledge-base');
  const [docContent, setDocContent] = useState(
    'European Union standard VAT rate is 19% in Germany (DE), 20% in France (FR), and 21% in Spain (ES). Direct refunds require verified customer invoice matching.'
  );
  const [docClassification, setDocClassification] = useState('INTERNAL');

  const {
    searchResults,
    searchLoading,
    searchExecuted,
    syncLoading,
    syncReport,
    search,
    syncDocument,
  } = useRAGSearch();

  const handleSearch = async (customQuery?: string) => {
    const q = customQuery || query;
    if (!q.trim()) return;
    await search(q, topK, isSystemAdmin);
  };

  const handleSyncDocument = async () => {
    if (!docContent.trim()) return;
    await syncDocument(pipelineId, docContent, docClassification);
  };

  const sampleQueries = [
    'VAT rates in Germany (DE)',
    'Customer refund requirements',
    'Financial invoice matching rules',
  ];

  return (
    <div className="space-y-6">
      {/* Header Banner */}
      <Card className="p-5">
        <h2 className="text-xl font-bold text-white flex items-center gap-2">
          <Database className="w-5 h-5 text-emerald-400" />
          Hybrid RAG & Vector Knowledge Engine
        </h2>
        <p className="text-xs text-slate-400 mt-1 max-w-2xl leading-relaxed">
          RBAC-Filtered Hybrid Retrieval combining Dense Vector Embeddings + BM25 Lexical Inverted Index with Reciprocal Rank Fusion (RRF) and incremental delta addition sync.
        </p>
      </Card>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* Left: Search Console (7 cols) */}
        <div className="lg:col-span-7 bg-slate-900 border border-slate-800 rounded-2xl overflow-hidden flex flex-col shadow-sm">
          <div className="bg-slate-950/80 border-b border-slate-800 px-4 py-3 flex items-center justify-between">
            <span className="text-xs font-bold text-white uppercase tracking-wider flex items-center gap-2">
              <Search className="w-4 h-4 text-emerald-400" /> Hybrid Search Testbench
            </span>
            <div className="flex items-center gap-2">
              <label className="text-[11px] text-slate-400 flex items-center gap-1.5 cursor-pointer">
                <input
                  type="checkbox"
                  checked={isSystemAdmin}
                  onChange={(e) => setIsSystemAdmin(e.target.checked)}
                  className="rounded bg-slate-800 border-slate-700 text-emerald-500 focus:ring-0"
                />
                Admin Bypass ACL
              </label>
            </div>
          </div>

          <div className="p-4 space-y-4">
            <div className="flex gap-2">
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Enter query or keywords..."
                className="flex-1 bg-slate-950 border border-slate-800 focus:border-emerald-500/50 rounded-xl px-4 py-2.5 text-sm text-white placeholder-slate-500 focus-visible:ring-2 focus-visible:ring-emerald-500/50"
              />
              <Button
                variant="primary"
                size="md"
                loading={searchLoading}
                icon={<Search className="w-3.5 h-3.5" />}
                onClick={() => handleSearch()}
              >
                {searchLoading ? 'Searching...' : 'Search'}
              </Button>
            </div>

            {/* Quick Sample Queries */}
            <div className="flex items-center gap-2 overflow-x-auto text-xs pt-0.5">
              <span className="text-slate-500 text-[11px] shrink-0 font-medium flex items-center gap-1">
                <Sparkles className="w-3 h-3 text-emerald-400" /> Samples:
              </span>
              {sampleQueries.map((sq, idx) => (
                <button
                  key={idx}
                  onClick={() => {
                    setQuery(sq);
                    handleSearch(sq);
                  }}
                  className="whitespace-nowrap px-3 py-1 bg-slate-950 hover:bg-slate-800 border border-slate-800 rounded-full text-[11px] text-slate-300 transition-colors"
                >
                  {sq}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-4 text-xs text-slate-400 pt-1">
              <span className="flex items-center gap-1 font-mono">
                <Sliders className="w-3.5 h-3.5 text-slate-500" /> Limit Top-K: {topK}
              </span>
              <input
                type="range"
                min="1"
                max="15"
                value={topK}
                onChange={(e) => setTopK(Number(e.target.value))}
                className="accent-emerald-500 bg-slate-800 h-1.5 rounded-lg appearance-none cursor-pointer w-32"
              />
            </div>

            {/* Results list */}
            <div className="space-y-3 pt-2">
              {searchExecuted && searchResults.length === 0 && !searchLoading && (
                <EmptyState
                  title="No documents found"
                  description="No document chunks found matching query and ACL credentials."
                />
              )}

              {searchResults.map((hit, idx) => (
                <Card
                  key={idx}
                  className="bg-slate-950 border-slate-800/80 space-y-2 hover:border-slate-700 transition"
                >
                  <div className="flex items-center justify-between text-xs font-mono">
                    <div className="flex items-center gap-2">
                      <Badge variant="success" size="xs">
                        {hit.matchSource}
                      </Badge>
                      <span className="text-slate-400 text-[11px]">Score: {hit.score.toFixed(4)}</span>
                    </div>
                    <Badge variant="default" size="xs">
                      {hit.classificationLevel}
                    </Badge>
                  </div>

                  <p className="text-xs text-slate-200 leading-relaxed font-sans">{hit.content}</p>

                  <div className="text-[10px] text-slate-500 font-mono truncate pt-2 border-t border-slate-900 flex items-center justify-between">
                    <span>Chunk: {hit.chunkId}</span>
                    <span>Doc: {hit.documentId}</span>
                  </div>
                </Card>
              ))}
            </div>
          </div>
        </div>

        {/* Right: Ingestion Console (5 cols) */}
        <div className="lg:col-span-5 bg-slate-900 border border-slate-800 rounded-2xl overflow-hidden flex flex-col shadow-sm">
          <div className="bg-slate-950/80 border-b border-slate-800 px-4 py-3 flex items-center justify-between">
            <span className="text-xs font-bold text-white uppercase tracking-wider flex items-center gap-2">
              <UploadCloud className="w-4 h-4 text-blue-400" /> Delta Ingestion Pipeline
            </span>
          </div>

          <div className="p-4 space-y-4 flex-1">
            <div>
              <label className="text-xs font-medium text-slate-400 block mb-1">Pipeline ID</label>
              <input
                type="text"
                value={pipelineId}
                onChange={(e) => setPipelineId(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-white font-mono focus:outline-none focus:border-slate-700"
              />
            </div>

            <div>
              <label className="text-xs font-medium text-slate-400 block mb-1">ACL Security Classification</label>
              <select
                value={docClassification}
                onChange={(e) => setDocClassification(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-white font-mono focus:outline-none focus:border-slate-700"
              >
                <option value="PUBLIC">PUBLIC</option>
                <option value="INTERNAL">INTERNAL</option>
                <option value="CONFIDENTIAL">CONFIDENTIAL</option>
                <option value="RESTRICTED">RESTRICTED</option>
              </select>
            </div>

            <div>
              <div className="flex items-center justify-between mb-1">
                <label className="text-xs font-medium text-slate-400">Document Content</label>
                <button
                  onClick={() =>
                    setDocContent(
                      'Orders over €1000 require senior financial manager approval before processing refunds. Currency conversions are calculated using European Central Bank daily rates.'
                    )
                  }
                  className="text-[10px] text-emerald-400 hover:underline flex items-center gap-1 font-mono"
                >
                  <FileText className="w-3 h-3" /> Load Sample 2
                </button>
              </div>
              <textarea
                value={docContent}
                onChange={(e) => setDocContent(e.target.value)}
                rows={5}
                className="w-full bg-slate-950 border border-slate-800 rounded-xl p-3 text-xs text-white font-mono focus:outline-none focus:border-slate-700 leading-relaxed"
              />
            </div>

            <Button
              variant="primary"
              size="md"
              loading={syncLoading}
              icon={<UploadCloud className="w-4 h-4" />}
              onClick={handleSyncDocument}
              className="w-full"
            >
              {syncLoading ? 'Ingesting Chunks...' : 'Trigger Incremental Delta Sync'}
            </Button>

            {/* Ingestion Report */}
            {syncReport && (
              <div className="p-4 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono space-y-2 animate-fade-in">
                <div className="flex items-center gap-1.5 text-emerald-400 font-bold">
                  <CheckCircle2 className="w-4 h-4" />
                  Delta Sync Complete
                </div>
                <div className="grid grid-cols-2 gap-2 text-[11px] text-slate-300 pt-1">
                  <div>Chunks Indexed: <span className="text-emerald-400 font-bold">{syncReport.chunksIndexed}</span></div>
                  <div>Docs Skipped: <span className="text-slate-400">{syncReport.unchangedDocumentsSkipped}</span></div>
                  <div>Tombstoned: <span className="text-slate-400">{syncReport.staleChunksTombstoned}</span></div>
                  <div>Duration: <span className="text-amber-400">{syncReport.executionDurationMs}ms</span></div>
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};
