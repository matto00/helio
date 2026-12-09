// What moved lately, derived from data the page already holds: an Output's
// history (a new high or low), and the dashboards' content and data change times (`GET /api/dashboard-changes`).

export type RecentChangeKind = "extreme" | "data" | "edit";

export interface RecentChange {
  key: string;
  kind: RecentChangeKind;
  text: string;
  /** Epoch ms of the change. */
  at: number;
  dashboardId: string;
}

export interface RecentExtremeSource {
  dashboardId: string;
  /** Output (or panel) name. */
  name: string;
  extreme: "high" | "low" | null;
  /** When the newest value was captured; `null` is skipped. */
  at: number | null;
}

export interface RecentDashboardSource {
  id: string;
  name: string;
  /** `meta.lastUpdated`: the fallback edit time when no change signal is available. */
  lastUpdated: string;
  contentUpdatedAt: string | null;
  dataUpdatedAt: string | null;
}

export const RECENT_WINDOW_MS = 7 * 24 * 3_600_000;
export const RECENT_LIMIT = 6;

function ms(iso: string | null): number | null {
  if (iso === null) return null;
  const value = Date.parse(iso);
  return Number.isFinite(value) ? value : null;
}

/** Newest first, at most `limit`, each within `windowMs` of `now`. One entry per dashboard per kind, one per Output. */
export function deriveRecentChanges(input: {
  now: number;
  extremes: readonly RecentExtremeSource[];
  dashboards: readonly RecentDashboardSource[];
  windowMs?: number;
  limit?: number;
}): RecentChange[] {
  const { now, extremes, dashboards } = input;
  const windowMs = input.windowMs ?? RECENT_WINDOW_MS;
  const limit = input.limit ?? RECENT_LIMIT;
  const within = (at: number | null): at is number =>
    at !== null && at <= now && now - at <= windowMs;
  const out: RecentChange[] = [];

  for (const source of extremes) {
    if (source.extreme === null || !within(source.at)) continue;
    out.push({
      key: `extreme:${source.dashboardId}:${source.name}`,
      kind: "extreme",
      text: `${source.name} hit a new ${source.extreme}`,
      at: source.at,
      dashboardId: source.dashboardId,
    });
  }

  for (const dashboard of dashboards) {
    const data = ms(dashboard.dataUpdatedAt);
    if (within(data)) {
      out.push({
        key: `data:${dashboard.id}`,
        kind: "data",
        text: `${dashboard.name} got new data`,
        at: data,
        dashboardId: dashboard.id,
      });
    }
    const edit = ms(dashboard.contentUpdatedAt) ?? ms(dashboard.lastUpdated);
    if (within(edit)) {
      out.push({
        key: `edit:${dashboard.id}`,
        kind: "edit",
        text: `You edited ${dashboard.name}`,
        at: edit,
        dashboardId: dashboard.id,
      });
    }
  }

  const seen = new Set<string>();
  return out
    .sort((a, b) => b.at - a.at)
    .filter((change) => (seen.has(change.key) ? false : (seen.add(change.key), true)))
    .slice(0, limit);
}
