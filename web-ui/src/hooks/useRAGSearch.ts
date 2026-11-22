import { useState, useCallback } from 'react';
import { ApiClient } from '../api/client';
import { RAGSearchHit, DeltaIngestionReport } from '../api/types';
import { useToast } from '../components/Toast';

export function useRAGSearch() {
  const { toast } = useToast();
  const [searchResults, setSearchResults] = useState<RAGSearchHit[]>([]);
  const [searchLoading, setSearchLoading] = useState(false);
  const [searchExecuted, setSearchExecuted] = useState(false);
  const [syncLoading, setSyncLoading] = useState(false);
  const [syncReport, setSyncReport] = useState<DeltaIngestionReport | null>(null);

  const search = useCallback(
    async (query: string, topK = 5, isSystemAdmin = true) => {
      if (!query.trim()) return [];
      setSearchLoading(true);
      setSearchExecuted(true);
      try {
        const res = await ApiClient.searchRAG({
          query,
          topK,
          tenantId: 'default-tenant',
          userId: 'admin@company.com',
          isSystemAdmin,
        });
        const hits = res.results || [];
        setSearchResults(hits);
        toast({
          type: 'info',
          title: 'Hybrid Search Complete',
          description: `Found ${res.totalHits} matching chunks across vector & lexical indices.`,
        });
        return hits;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Search Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setSearchLoading(false);
      }
    },
    [toast]
  );

  const syncDocument = useCallback(
    async (pipelineId: string, content: string, classification: string) => {
      if (!content.trim()) return null;
      setSyncLoading(true);
      setSyncReport(null);
      try {
        const report = await ApiClient.syncRAG({
          pipelineId,
          tenantId: 'default-tenant',
          documents: [
            {
              documentId: `doc-${Date.now()}`,
              content,
              classification,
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
        return report;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Ingestion Error',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setSyncLoading(false);
      }
    },
    [toast]
  );

  return {
    searchResults,
    searchLoading,
    searchExecuted,
    syncLoading,
    syncReport,
    search,
    syncDocument,
  };
}
