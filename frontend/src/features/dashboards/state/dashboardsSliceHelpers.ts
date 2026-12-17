import type { Dashboard } from "../types/dashboard";
import { isRealDashboardId } from "../services/dashboardApiPath";

// HEL-2135 D3: a missing dashboard id (absent from a response, or the text "undefined"/"null") must never become the
// selection. It is stored as `null`, the state the shell already handles: no panel fetch and the "No dashboard open"
// empty state. With `undefined` the panel list would throw on render (`usePanelListZoom`) or load forever.
export function realIdOrNull(id: unknown): string | null {
  return isRealDashboardId(id) ? id : null;
}

// The backend guarantees dashboards are returned sorted by lastUpdated desc,
// so the first owned item is always the most recently updated one the user owns.
// HEL-1773: shared dashboards (accessRole editor/viewer) are in `items` so they can be opened, but the default
// landing dashboard is one the user owns; an item with no role (a hand-built fixture) counts as owned.
// HEL-1782 (owner ruling 1): only when the user owns NONE does the landing fall back to the first listed item, which is
// the most recently updated shared dashboard.
export function getMostRecentDashboardId(dashboards: Dashboard[]): string | null {
  const owned = dashboards.find((d) => d.accessRole === undefined || d.accessRole === "owner");
  return realIdOrNull((owned ?? dashboards[0])?.id);
}

// HEL-1457: a response that is NOT adopted over a newer local layout keeps the local layout BY REFERENCE and
// the OLD `layoutVersion` with it, so the store's (layout, layoutVersion) pair stays "this layout, derived from
// that server version" and a later re-baseline can never pair a local layout with a version that already
// includes another writer's items.
export function keepLocalLayout(response: Dashboard, local: Dashboard): Dashboard {
  return withKnownFlag(local, {
    ...response,
    layout: local.layout,
    layoutVersion: local.layoutVersion,
  });
}

// HEL-2043 (evaluation-5): the assistant opens over a live page, so a dashboard that arrives from outside the layout save (an
// apply or an Undo of a patch set) can land while the open page holds a layout change that is not saved yet. It gives its
// name and appearance but never replaces that layout, nor the layout version it was derived from (keepLocalLayout): the
// later save is accepted, or meets the version conflict the server answers with and the existing 409 path, never lost.
export function withPendingLayoutKept(
  found: Dashboard,
  state: { items: Dashboard[]; hasPendingLayout: boolean; selectedDashboardId: string | null },
): Dashboard {
  const local = state.items.find((d) => d.id === found.id);
  return local && state.hasPendingLayout && state.selectedDashboardId === found.id
    ? keepLocalLayout(found, local)
    : found;
}

// HEL-1646: only the list route emits `hasPipelineFedPanels`, so every single-dashboard response that replaces an
// existing item (rename, appearance, layout, repair, upsert) must carry the previously-known value forward instead
// of silently dropping it. Applied at every replace site; only `fetchDashboards.fulfilled` overwrites from the wire.
//
// HEL-1773: `accessRole` is carried the same way. Only the list route (and the owner-only create/duplicate/repair
// responses) send it, so a patch-set apply, layout save or rename response that omits it must not erase the role the
// list reported: losing it would turn a viewer's dashboard back into one the fail-closed rule re-derives from `ownerId`.
export function withKnownFlag(prev: Dashboard, next: Dashboard): Dashboard {
  let merged = next;
  if (merged.hasPipelineFedPanels === undefined && prev.hasPipelineFedPanels !== undefined) {
    merged = { ...merged, hasPipelineFedPanels: prev.hasPipelineFedPanels };
  }
  if (merged.accessRole === undefined && prev.accessRole !== undefined) {
    merged = { ...merged, accessRole: prev.accessRole };
  }
  return merged;
}

// HEL-1119: push-or-replace-by-id, shared by every reducer that adds a
// single dashboard to `items` outside of a full `fetchDashboards` replace
// (create/duplicate/import/applyProposal, plus the `dashboardUpserted`
// action). A bare `.push(...)` here can duplicate the entry when a
// concurrent `fetchDashboards` refetch resolves first with a payload that
// already contains this same dashboard (the create had already committed
// server-side before the list fetch ran) — the refetch's wholesale replace
// puts it in `items` once, and the create/duplicate/import thunk's own
// `.fulfilled` then pushed it again.
export function upsertDashboardById(items: Dashboard[], dashboard: Dashboard): void {
  // HEL-2135 D3: a dashboard with no real id is never listed (the rail crashes on it). Reported by the thunk that got it.
  if (!isRealDashboardId(dashboard.id)) return;
  const index = items.findIndex((d) => d.id === dashboard.id);
  if (index === -1) {
    items.push(dashboard);
  } else {
    items[index] = withKnownFlag(items[index], dashboard);
  }
}

/** HEL-2135 D3: the list without any dashboard that has no real id (a reducer stays pure, so reporting is the caller's). */
export function realDashboards(dashboards: Dashboard[]): Dashboard[] {
  return dashboards.filter((d) => isRealDashboardId(d.id));
}

/** Report, from outside a reducer, each dashboard of a response that has no real id; returns the response unchanged. */
export function reportIdLess<T extends Dashboard | Dashboard[]>(source: string, response: T): T {
  for (const d of Array.isArray(response) ? response : [response]) {
    if (!isRealDashboardId(d.id)) {
      console.error(`${source}: a response with no dashboard id was ignored (id: ${String(d.id)})`);
    }
  }
  return response;
}
