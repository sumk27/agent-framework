import { useState, useEffect, useCallback } from 'react';
import { ApiClient } from '../api/client';

export type ClusterHealthStatus = 'UP' | 'DOWN' | 'CHECKING';

interface UseClusterHealthOptions {
  /** Polling interval in ms. Default: 15000 */
  intervalMs?: number;
  /** Whether to start polling immediately. Default: true */
  enabled?: boolean;
}

/**
 * Shared hook for cluster health polling.
 * Replaces duplicate health check logic across Header and Navigation.
 */
export function useClusterHealth(options: UseClusterHealthOptions = {}) {
  const { intervalMs = 15000, enabled = true } = options;
  const [status, setStatus] = useState<ClusterHealthStatus>('CHECKING');
  const [lastChecked, setLastChecked] = useState<string>('');

  const check = useCallback(async () => {
    try {
      const res = await ApiClient.checkClusterHealth();
      setStatus(res.status === 'UP' ? 'UP' : 'DOWN');
    } catch {
      setStatus('DOWN');
    }
    setLastChecked(new Date().toLocaleTimeString());
  }, []);

  useEffect(() => {
    if (!enabled) return;

    let isMounted = true;
    const run = async () => {
      try {
        const res = await ApiClient.checkClusterHealth();
        if (isMounted) setStatus(res.status === 'UP' ? 'UP' : 'DOWN');
      } catch {
        if (isMounted) setStatus('DOWN');
      }
      if (isMounted) setLastChecked(new Date().toLocaleTimeString());
    };

    run();
    const interval = setInterval(run, intervalMs);
    return () => {
      isMounted = false;
      clearInterval(interval);
    };
  }, [intervalMs, enabled]);

  return { status, lastChecked, refresh: check };
}
