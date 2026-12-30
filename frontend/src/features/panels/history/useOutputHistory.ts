import { useCallback, useEffect, useRef, useSyncExternalStore } from "react";

import { useJoinsDashboardReads } from "../hooks/dashboardReads";
import { subscribeToPipelineTerminal } from "../services/pipelineRunFanout";
import {
  getCachedHistory,
  getForgottenCount,
  invalidateHistory,
  loadHistory,
  outputHistoryKey,
  publicHistoryKey,
  refreshHistory,
  subscribeHistory,
} from "./outputHistoryCache";
import {
  fetchOutputHistory,
  fetchPublicOutputHistory,
  type OutputHistory,
} from "./outputHistoryService";

/** Where a metric panel reads its history: the authenticated per-Output route (default), or the
 *  token-authorized public panel route (HEL-1275 design.md D4). */
export type HistorySource = { variant: "public"; dashboardId: string; token?: string };

/** HEL-1275 — the shared history read for one metric panel. `null` while loading or unavailable
 *  (a failed read is silent: the panel keeps its loaded-rows rendering). Fetches nothing unless
 *  `enabled` (metric-kind Outputs only). Only the authenticated key subscribes to pipeline-terminal
 *  events; a public viewer fetches once on mount, like public provenance. */
export function useOutputHistory(
  outputId: string,
  panelId: string,
  pipelineId: string | undefined,
  source: HistorySource | undefined,
  enabledRequested: boolean,
  /** The Output config's current `compare` (null-normalised). A cached history resolved for a
   *  different comparison is refetched, once per distinct expected value (cannot loop). */
  expectedCompare: string | null,
): OutputHistory | null {
  const isPublic = source !== undefined;
  // HEL-1780: a non-owner panel passes a per-panel source (`{variant: "public", dashboardId}`, no token), so its history
  // is read through `/api/dashboards/:id/panels/:panelId/history`; the Output route is only ever the owner's.
  const enabled = enabledRequested;
  const key = source ? publicHistoryKey(source.dashboardId, panelId) : outputHistoryKey(outputId);
  const publicDashboardId = source?.dashboardId;
  const publicToken = source?.token;
  const join = useJoinsDashboardReads();
  const fetcher = useCallback(
    (): Promise<OutputHistory> =>
      publicDashboardId !== undefined
        ? fetchPublicOutputHistory(publicDashboardId, panelId, publicToken)
        : join
          ? fetchOutputHistory(outputId, { join })
          : fetchOutputHistory(outputId),
    [publicDashboardId, publicToken, panelId, outputId, join],
  );

  const history = useSyncExternalStore(subscribeHistory, () => getCachedHistory(key));

  const forgotten = useSyncExternalStore(subscribeHistory, getForgottenCount);
  useEffect(() => {
    if (!enabled || getCachedHistory(key)) return;
    loadHistory(key, fetcher, join).catch(() => undefined);
  }, [enabled, key, fetcher, forgotten, join]);

  const refetchedFor = useRef<{ key: string; compare: string | null } | null>(null);
  useEffect(() => {
    if (!enabled || !history || (history.compare ?? null) === expectedCompare) return;
    const done = refetchedFor.current;
    if (done && done.key === key && done.compare === expectedCompare) return;
    refetchedFor.current = { key, compare: expectedCompare };
    invalidateHistory(key);
    loadHistory(key, fetcher, join).catch(() => undefined);
  }, [enabled, history, expectedCompare, key, fetcher, join]);

  useEffect(() => {
    if (!enabled || isPublic || !pipelineId) return;
    return subscribeToPipelineTerminal(pipelineId, () => refreshHistory(key, fetcher, join));
  }, [enabled, isPublic, pipelineId, key, fetcher, join]);

  return enabled ? (history ?? null) : null;
}
