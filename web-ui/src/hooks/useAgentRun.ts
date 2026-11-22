import { useState, useEffect, useCallback } from 'react';
import { ApiClient } from '../api/client';
import { RunDetailResponse } from '../api/types';
import { useToast } from '../components/Toast';

export function useAgentRun(agentName: string) {
  const { toast } = useToast();
  const [activeRunId, setActiveRunId] = useState<string | null>(null);
  const [runDetails, setRunDetails] = useState<RunDetailResponse | null>(null);
  const [loadingDetails, setLoadingDetails] = useState(false);
  const [creatingRun, setCreatingRun] = useState(false);
  const [recentRunIds, setRecentRunIds] = useState<string[]>([]);
  const [approvalSubmitting, setApprovalSubmitting] = useState(false);

  const loadRunDetails = useCallback(async (id: string) => {
    setLoadingDetails(true);
    try {
      const details = await ApiClient.getRunDetails(id);
      setRunDetails(details);
      return details;
    } catch (err) {
      console.warn('Failed to load run details', err);
      return null;
    } finally {
      setLoadingDetails(false);
    }
  }, []);

  const createRun = useCallback(
    async (prompt: string, environment: 'dev' | 'prod') => {
      if (!prompt.trim()) return null;
      setCreatingRun(true);
      try {
        const res = await ApiClient.createAsyncRun(agentName, { prompt, environment });
        setActiveRunId(res.runId);
        setRecentRunIds((prev) => [res.runId, ...prev.filter((id) => id !== res.runId)]);
        toast({
          type: 'info',
          title: 'Run Submitted to Temporal',
          description: `Run ID: ${res.runId} started in [${environment}].`,
        });
        await loadRunDetails(res.runId);
        return res.runId;
      } catch (err) {
        toast({
          type: 'error',
          title: 'Failed to Start Run',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setCreatingRun(false);
      }
    },
    [agentName, toast, loadRunDetails]
  );

  const submitApproval = useCallback(
    async (runId: string, approved: boolean, comments: string, modifiedArguments?: Record<string, any>) => {
      setApprovalSubmitting(true);
      try {
        await ApiClient.submitApproval(runId, {
          approved,
          comments: comments || (approved ? 'Approved by operator' : 'Rejected by operator'),
          modifiedArguments,
        });
        toast({
          type: approved ? 'success' : 'error',
          title: approved ? (modifiedArguments ? 'Action Approved with Edits' : 'Action Approved') : 'Action Rejected',
          description: `Run ${runId} updated by operator.`,
        });
        await loadRunDetails(runId);
      } catch (err) {
        toast({
          type: 'error',
          title: 'Approval Submission Failed',
          description: err instanceof Error ? err.message : String(err),
        });
        throw err;
      } finally {
        setApprovalSubmitting(false);
      }
    },
    [toast, loadRunDetails]
  );

  // Subscribe to real-time events for active run
  useEffect(() => {
    if (!activeRunId) return;

    loadRunDetails(activeRunId);

    const unsubscribe = ApiClient.streamRunEvents(activeRunId, {
      onStatus: () => loadRunDetails(activeRunId),
      onCheckpoint: () => loadRunDetails(activeRunId),
      onDone: () => loadRunDetails(activeRunId),
    });

    const interval = setInterval(() => {
      if (runDetails?.status === 'RUNNING' || runDetails?.status === 'WAITING_APPROVAL') {
        loadRunDetails(activeRunId);
      }
    }, 2500);

    return () => {
      unsubscribe();
      clearInterval(interval);
    };
  }, [activeRunId, loadRunDetails, runDetails?.status]);

  return {
    activeRunId,
    setActiveRunId,
    runDetails,
    loadingDetails,
    creatingRun,
    recentRunIds,
    approvalSubmitting,
    createRun,
    submitApproval,
    refreshRun: () => activeRunId && loadRunDetails(activeRunId),
  };
}
