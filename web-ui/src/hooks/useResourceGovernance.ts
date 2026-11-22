import { useState, useCallback } from 'react';
import { ApiClient } from '../api/client';
import { ResourceObjectDto, EvaluateAuthResponse } from '../api/types';
import { useToast } from '../components/Toast';

export function useResourceGovernance() {
  const { toast } = useToast();
  const [resources, setResources] = useState<ResourceObjectDto[]>([]);
  const [loadingResources, setLoadingResources] = useState(false);
  const [evalResult, setEvalResult] = useState<EvaluateAuthResponse | null>(null);
  const [evaluating, setEvaluating] = useState(false);

  const fetchResources = useCallback(
    async (fallbackData: ResourceObjectDto[] = []) => {
      setLoadingResources(true);
      try {
        const data = await ApiClient.getResources('acme');
        if (data && data.length > 0) {
          setResources(data);
        } else {
          setResources(fallbackData);
        }
      } catch {
        setResources(fallbackData);
      } finally {
        setLoadingResources(false);
      }
    },
    []
  );

  const evaluateAuth = useCallback(
    async (params: {
      userId: string;
      groups: string[];
      isSystemAdmin: boolean;
      targetArn: string;
      action: string;
      agentArn?: string;
    }) => {
      setEvaluating(true);
      setEvalResult(null);
      try {
        const res = await ApiClient.evaluateAuth({
          userId: params.userId,
          tenantId: 'acme',
          groups: params.groups,
          isSystemAdmin: params.isSystemAdmin,
          targetArn: params.targetArn,
          action: params.action,
          agentArn: params.agentArn || undefined,
          agentAllowedActions: params.agentArn ? ['tool:read', 'agent:execute'] : undefined,
        });
        setEvalResult(res);
        toast({
          type: res.allowed ? 'success' : 'error',
          title: res.allowed ? 'Access Granted' : 'Access Denied',
          description: res.reason,
        });
        return res;
      } catch (err) {
        toast({ type: 'error', title: 'Evaluation Error', description: String(err) });
        throw err;
      } finally {
        setEvaluating(false);
      }
    },
    [toast]
  );

  return {
    resources,
    loadingResources,
    evalResult,
    evaluating,
    fetchResources,
    evaluateAuth,
    setResources,
  };
}
