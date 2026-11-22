import React, { useState } from 'react';
import {
  Search,
  UploadCloud,
  CheckCircle2,
  Sliders,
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
    <div className="max-w-6xl mx-auto space-y-5 py-2">
      {/* Top Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-3 border-b border-zinc-800/60">
        <div>
          <h1 className="text-base font-semibold text-zinc-100 tracking-tight">Knowledge Engine & RAG</h1>
          <p className="text-xs text-zinc-500 mt-0.5">
            Hybrid Dense Vector + BM25 Lexical retrieval with Reciprocal Rank Fusion.
          </p>
        </div>

        <label className="text-xs text-zinc-400 flex items-center gap-2 cursor-pointer select-none">
          <input
            type="checkbox"
            checked={isSystemAdmin}
            onChange={(e) => setIsSystemAdmin(e.target.checked)}
            className="rounded bg-zinc-900 border-zinc-700 text-zinc-200 focus:ring-0"
          />
          <span>Bypass ACL (Admin)</span>
        </label>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        {/* Left: Search Testbench (7 cols) */}
        <div className="lg:col-span-7 space-y-4">
          <Card className="space-y-3 p-4">
            <span className="text-xs font-medium text-zinc-300">Hybrid Query Console</span>

            <div className="flex gap-2">
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Enter query..."
                className="flex-1 bg-zinc-950 border border-zinc-800/80 rounded-lg px-3 py-1.5 text-xs text-zinc-200 placeholder-zinc-500 focus-visible:ring-1 focus-visible:ring-zinc-400"
              />
              <Button
                variant="primary"
                size="sm"
                loading={searchLoading}
                onClick={() => handleSearch()}
              >
                Search
              </Button>
            </div>

            {/* Quick Sample Queries */}
            <div className="flex items-center gap-1.5 overflow-x-auto text-[11px] pt-1">
              <span className="text-zinc-500 shrink-0">Samples:</span>
              {sampleQueries.map((sq, idx) => (
                <button
                  key={idx}
                  onClick={() => {
                    setQuery(sq);
                    handleSearch(sq);
                  }}
                  className="whitespace-nowrap px-2 py-0.5 bg-zinc-900/60 hover:bg-zinc-800 border border-zinc-800/70 rounded text-[11px] text-zinc-400 hover:text-zinc-200 transition"
                >
                  {sq}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-3 text-[11px] text-zinc-500 pt-1">
              <span className="flex items-center gap-1 font-mono">
                <Sliders className="w-3 h-3 text-zinc-500" /> Top-K: {topK}
              </span>
              <input
                type="range"
                min="1"
                max="15"
                value={topK}
                onChange={(e) => setTopK(Number(e.target.value))}
                className="accent-zinc-400 bg-zinc-800 h-1 rounded appearance-none cursor-pointer w-24"
              />
            </div>
          </Card>

          {/* Results list */}
          <div className="space-y-2.5">
            {searchExecuted && searchResults.length === 0 && !searchLoading && (
              <EmptyState
                title="No matching documents"
                description="Try a different query or adjust your ACL settings."
              />
            )}

            {searchResults.map((hit, idx) => (
              <Card key={idx} className="p-3.5 space-y-2 hover:border-zinc-700/80 transition">
                <div className="flex items-center justify-between text-xs font-mono">
                  <div className="flex items-center gap-2">
                    <Badge variant="subtle" size="xs">
                      {hit.matchSource}
                    </Badge>
                    <span className="text-zinc-500 text-[11px]">Score: {hit.score.toFixed(4)}</span>
                  </div>
                  <span className="text-[10px] uppercase font-mono text-zinc-500 px-1.5 py-0.5 bg-zinc-900 rounded border border-zinc-800/60">
                    {hit.classificationLevel}
                  </span>
                </div>

                <p className="text-xs text-zinc-300 leading-relaxed font-sans">{hit.content}</p>

                <div className="text-[10px] text-zinc-500 font-mono truncate pt-2 border-t border-zinc-800/60 flex items-center justify-between">
                  <span>Chunk: {hit.chunkId}</span>
                  <span>Doc: {hit.documentId}</span>
                </div>
              </Card>
            ))}
          </div>
        </div>

        {/* Right: Ingestion Console (5 cols) */}
        <div className="lg:col-span-5">
          <Card className="p-4 space-y-3">
            <span className="text-xs font-medium text-zinc-300 flex items-center gap-1.5">
              <UploadCloud className="w-3.5 h-3.5 text-zinc-400" />
              Incremental Delta Ingestion
            </span>

            <div className="space-y-2.5">
              <div>
                <label className="text-[11px] text-zinc-400 block mb-1">Pipeline ID</label>
                <input
                  type="text"
                  value={pipelineId}
                  onChange={(e) => setPipelineId(e.target.value)}
                  className="w-full bg-zinc-950 border border-zinc-800/80 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 font-mono focus:border-zinc-700"
                />
              </div>

              <div>
                <label className="text-[11px] text-zinc-400 block mb-1">ACL Classification</label>
                <select
                  value={docClassification}
                  onChange={(e) => setDocClassification(e.target.value)}
                  className="w-full bg-zinc-950 border border-zinc-800/80 rounded-lg px-2.5 py-1.5 text-xs text-zinc-200 font-mono focus:border-zinc-700"
                >
                  <option value="PUBLIC">PUBLIC</option>
                  <option value="INTERNAL">INTERNAL</option>
                  <option value="CONFIDENTIAL">CONFIDENTIAL</option>
                  <option value="RESTRICTED">RESTRICTED</option>
                </select>
              </div>

              <div>
                <div className="flex items-center justify-between mb-1">
                  <label className="text-[11px] text-zinc-400">Document Text</label>
                  <button
                    onClick={() =>
                      setDocContent(
                        'Orders over €1000 require senior financial manager approval before processing refunds. Currency conversions are calculated using European Central Bank daily rates.'
                      )
                    }
                    className="text-[10px] text-zinc-400 hover:text-zinc-200 flex items-center gap-1 font-mono transition"
                  >
                    <FileText className="w-3 h-3" /> Load Sample
                  </button>
                </div>
                <textarea
                  value={docContent}
                  onChange={(e) => setDocContent(e.target.value)}
                  rows={4}
                  className="w-full bg-zinc-950 border border-zinc-800/80 rounded-lg p-2.5 text-xs text-zinc-200 font-mono focus:border-zinc-700 leading-relaxed"
                />
              </div>

              <Button
                variant="secondary"
                size="sm"
                loading={syncLoading}
                onClick={handleSyncDocument}
                className="w-full"
              >
                {syncLoading ? 'Ingesting Chunks...' : 'Trigger Delta Sync'}
              </Button>

              {/* Ingestion Report */}
              {syncReport && (
                <div className="p-3 rounded-lg bg-zinc-950 border border-zinc-800 text-xs font-mono space-y-1.5 animate-fade-in">
                  <div className="flex items-center gap-1.5 text-emerald-400 text-[11px] font-semibold">
                    <CheckCircle2 className="w-3.5 h-3.5" />
                    Delta Sync Complete
                  </div>
                  <div className="grid grid-cols-2 gap-1.5 text-[10px] text-zinc-400 pt-0.5">
                    <div>Indexed: <span className="text-zinc-200">{syncReport.chunksIndexed} chunks</span></div>
                    <div>Skipped: <span className="text-zinc-200">{syncReport.unchangedDocumentsSkipped}</span></div>
                    <div>Duration: <span className="text-zinc-200">{syncReport.executionDurationMs}ms</span></div>
                  </div>
                </div>
              )}
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
};
