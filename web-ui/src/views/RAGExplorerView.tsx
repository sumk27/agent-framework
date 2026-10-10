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
import { ApiClient } from '../api/client';
import { RAGSearchHit, DeltaIngestionReport } from '../api/types';
import { useToast } from '../components/Toast';

export const RAGExplorerView: React.FC = () => {
  const { toast } = useToast();

  // Search state
  const [query, setQuery] = useState('European VAT calculation policy and refunds');
  const [topK, setTopK] = useState(5);
  const [isSystemAdmin, setIsSystemAdmin] = useState(true);
  const [searchLoading, setSearchLoading] = useState(false);
  const [searchResults, setSearchResults] = useState<RAGSearchHit[]>([]);
  const [searchExecuted, setSearchExecuted] = useState(false);

  // Ingestion state
  const [pipelineId, setPipelineId] = useState('support-knowledge-base');
  const [docContent, setDocContent] = useState(
    'European Union standard VAT rate is 19% in Germany (DE), 20% in France (FR), and 21% in Spain (ES). Direct refunds require verified customer invoice matching.'
  );
  const [docClassification, setDocClassification] = useState('INTERNAL');
  const [syncLoading, setSyncLoading] = useState(false);
  const [syncReport, setSyncReport] = useState<DeltaIngestionReport | null>(null);

  const handleSearch = async (customQuery?: string) => {
    const q = customQuery || query;
    if (!q.trim()) return;
    setSearchLoading(true);
    setSearchExecuted(true);
    try {
      const res = await ApiClient.searchRAG({
        query: q,
        topK,
        tenantId: 'default-tenant',
        userId: 'admin@company.com',
        isSystemAdmin,
      });
      setSearchResults(res.results || []);
      toast({
        type: 'info',
        title: 'Hybrid Search Complete',
        description: `Found ${res.totalHits} matching chunks across vector & lexical indices.`,
      });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Search Failed',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setSearchLoading(false);
    }
  };

  const handleSyncDocument = async () => {
    if (!docContent.trim()) return;
    setSyncLoading(true);
    setSyncReport(null);
    try {
      const report = await ApiClient.syncRAG({
        pipelineId,
        tenantId: 'default-tenant',
        documents: [
          {
            documentId: `doc-${Date.now()}`,
            content: docContent,
            classification: docClassification,
            ownerGroup: 'customer-support',
          },
        ],
      });
      setSyncReport(report);
      toast({
        type: 'success',
        title: 'Document Ingestion Complete',
        description: `Indexed ${report.chunksIndexed} chunks into Vector & BM25 stores.`,
      });
    } catch (err: unknown) {
      toast({
        type: 'error',
        title: 'Ingestion Error',
        description: err instanceof Error ? err.message : String(err),
      });
    } finally {
      setSyncLoading(false);
    }
  };

  const sampleQueries = [
    'VAT rates in Germany (DE)',
    'Customer refund requirements',
    'Financial invoice matching rules',
  ];

  return (
    <div className="space-y-6">
      {/* Header Banner */}
      <div className="bg-slate-900 border border-slate-800 p-5 rounded-2xl shadow-sm">
        <h2 className="text-xl font-bold text-white flex items-center gap-2">
          <Database className="w-5 h-5 text-emerald-400" />
          Hybrid RAG & Vector Knowledge Engine
        </h2>
        <p className="text-xs text-slate-400 mt-1 max-w-2xl">
          RBAC-Filtered Hybrid Retrieval combining Dense Vector Embeddings + BM25 Lexical Inverted Index with Reciprocal Rank Fusion (RRF) and incremental delta addition sync.
        </p>
      </div>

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
                className="flex-1 bg-slate-950 border border-slate-800 focus:border-emerald-500/50 rounded-xl px-4 py-2.5 text-sm text-white placeholder-slate-500 focus:outline-none"
              />
              <button
                onClick={() => handleSearch()}
                disabled={searchLoading}
                className="px-5 py-2.5 bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white font-semibold rounded-xl text-xs transition flex items-center gap-1.5 shadow-md shadow-emerald-950/30 shrink-0"
              >
                <Search className="w-3.5 h-3.5" />
                {searchLoading ? 'Searching...' : 'Search'}
              </button>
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
                  className="whitespace-nowrap px-3 py-1 bg-slate-950 hover:bg-slate-800 border border-slate-800 rounded-full text-[11px] text-slate-300 transition"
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
                <div className="text-center py-12 text-xs text-slate-500 bg-slate-950 rounded-xl border border-slate-800/80">
                  No document chunks found matching query and ACL credentials.
                </div>
              )}

              {searchResults.map((hit, idx) => (
                <div
                  key={idx}
                  className="p-4 rounded-xl bg-slate-950 border border-slate-800/80 space-y-2 hover:border-slate-700 transition shadow-sm"
                >
                  <div className="flex items-center justify-between text-xs font-mono">
                    <div className="flex items-center gap-2">
                      <span className="px-2 py-0.5 rounded-full bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 text-[10px] font-bold">
                        {hit.matchSource}
                      </span>
                      <span className="text-slate-400 text-[11px]">Score: {hit.score.toFixed(4)}</span>
                    </div>
                    <span className="px-2 py-0.5 rounded bg-slate-800 text-slate-300 text-[10px] font-semibold">
                      {hit.classificationLevel}
                    </span>
                  </div>

                  <p className="text-xs text-slate-200 leading-relaxed font-sans">{hit.content}</p>

                  <div className="text-[10px] text-slate-500 font-mono truncate pt-2 border-t border-slate-900 flex items-center justify-between">
                    <span>Chunk: {hit.chunkId}</span>
                    <span>Doc: {hit.documentId}</span>
                  </div>
                </div>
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
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-white font-mono focus:outline-none"
              />
            </div>

            <div>
              <label className="text-xs font-medium text-slate-400 block mb-1">ACL Security Classification</label>
              <select
                value={docClassification}
                onChange={(e) => setDocClassification(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-xl px-3 py-2 text-xs text-white font-mono focus:outline-none"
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
                className="w-full bg-slate-950 border border-slate-800 rounded-xl p-3 text-xs text-white font-mono focus:outline-none leading-relaxed"
              />
            </div>

            <button
              onClick={handleSyncDocument}
              disabled={syncLoading}
              className="w-full py-2.5 bg-blue-600 hover:bg-blue-500 disabled:opacity-50 text-white font-semibold rounded-xl text-xs transition flex items-center justify-center gap-2 shadow-md shadow-blue-950/30"
            >
              <UploadCloud className="w-4 h-4" />
              {syncLoading ? 'Ingesting Chunks...' : 'Trigger Incremental Delta Sync'}
            </button>

            {/* Ingestion Report */}
            {syncReport && (
              <div className="p-4 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono space-y-2">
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
