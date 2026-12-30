import { httpClient } from "../../../services/httpClient";
import { runReadGet } from "../../../services/runReadBatch";
import { dashboardApiPath } from "../../dashboards/services/dashboardApiPath";
import { shareTokenHeaders } from "../../dashboards/services/shareTokenHeaders";

/** HEL-1275 — client shapes of L3's `GET /api/outputs/:id/history` and the public
 *  `GET /api/dashboards/:dashboardId/panels/:panelId/history` (share token in the `X-Share-Token` header), folded into ONE shape: the
 *  public variant structurally has no `outputId`/`runId`/`triggerSource`, so those are optional. */
export interface HistoryResolvedPoint {
  capturedAt: string;
  rowCount: number;
  /** `null` for a non-metric Output (and for a non-finite metric). */
  value: number | null;
  /** HEL-1277 — the point's stored chart series; `null` when its summary has none. */
  series?: HistorySeries | null;
  /** The field/aggregation the stored summary's metric used (HEL-1326); `null` for no metric,
   *  absent from an older server. */
  metric?: { field: string; agg: string | null } | null;
}

/** HEL-1277 — a stored reduced chart series (`schemas/outputs/*` `seriesSummary`). */
export interface HistorySeries {
  mode: "grouped" | "rows";
  x: string;
  y: string;
  agg: string | null;
  points: [unknown, number | null][];
  totalPoints: number;
  downsampled: boolean;
}

export interface HistoryColumnStats {
  count: number;
  sum: number | null;
  min: number | null;
  max: number | null;
}

export interface HistorySparklinePoint {
  capturedAt: string;
  value: number | null;
}

export interface HistoryPointMetric {
  field: string;
  agg: string | null;
  value: number | null;
}

export interface HistoryPoint {
  capturedAt: string;
  rowCount: number;
  summary: {
    metric?: HistoryPointMetric | null;
    series?: HistorySeries | null;
    columns?: Record<string, HistoryColumnStats>;
  } & Record<string, unknown>;
  /** Absent on the public variant. */
  id?: string;
  /** Absent on the public variant. */
  hasPayload?: boolean;
  runId?: string | null;
  triggerSource?: string;
}

export interface OutputHistory {
  outputId?: string;
  compare: string | null;
  current: HistoryResolvedPoint | null;
  baseline: HistoryResolvedPoint | null;
  delta: number | null;
  pct: number | null;
  availableFrom: string | null;
  /** Oldest first. */
  sparkline: HistorySparklinePoint[];
  /** Newest first. */
  points: HistoryPoint[];
}

export function fetchOutputHistory(
  outputId: string,
  options: { limit?: number; join?: boolean } = {},
): Promise<OutputHistory> {
  const single = async () => {
    const response = await httpClient.get<OutputHistory>(`/api/outputs/${outputId}/history`, {
      params: options.limit === undefined ? undefined : { limit: options.limit },
    });
    return response.data;
  };
  // HEL-2276 D10: a dashboard card's read (`join`) goes with the page's other reads. A joint read has no `limit`.
  return runReadGet(
    { kind: "history", outputId },
    single,
    (body) => body as OutputHistory,
    options.join === true && options.limit === undefined,
  );
}

/** HEL-1277 — `GET /api/outputs/:id/history/:pointId/rows`: a point's stored row payload
 *  (authenticated only; there is no public counterpart). */
export async function fetchHistoryPointRows(
  outputId: string,
  pointId: string,
): Promise<{ rows: Record<string, unknown>[]; rowCount: number; columns?: string[] }> {
  const response = await httpClient.get<{
    rows: Record<string, unknown>[];
    rowCount: number;
    columns?: string[];
  }>(`/api/outputs/${outputId}/history/${pointId}/rows`);
  return response.data;
}

export async function fetchPublicOutputHistory(
  dashboardId: string,
  panelId: string,
  token?: string,
): Promise<OutputHistory> {
  const response = await httpClient.get<OutputHistory>(
    dashboardApiPath(dashboardId, "panels", panelId, "history"),
    shareTokenHeaders(token),
  );
  return response.data;
}
