/**
 * Dashboard envelope, layout and snapshot response shapes (plus the shared `Paged`/`ResourceMeta` envelopes).
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

/** `PagedResult[T]` — items + pagination envelope (PaginationProtocol). */
export interface Paged<T> {
  items: T[];
  total: number;
  offset: number;
  limit: number;
}

export interface ResourceMeta {
  /** Omitted (HEL-1216) for any caller who is neither the dashboard owner nor the panel creator on the public panel-list route. */
  createdBy?: string;
  createdAt: string;
  lastUpdated: string;
}

export interface DashboardLayoutItem {
  panelId: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface DashboardLayout {
  lg: DashboardLayoutItem[];
  md: DashboardLayoutItem[];
  sm: DashboardLayoutItem[];
  xs: DashboardLayoutItem[];
}

/** HEL-2029/2083: a dashboard's optional background canvas, mirroring
 *  `schemas/dashboards/dashboard-appearance.schema.json#/$defs/canvas`. Omitted on the wire when absent. */
export type DashboardCanvas =
  | {
      kind: "gradient";
      stops: string[];
      direction: "to-bottom" | "to-right" | "to-bottom-right" | "to-top-right" | "radial";
    }
  | { kind: "texture"; texture: "grain" | "paper" }
  | { kind: "image"; uploadId: string; fit: "cover" | "contain" };

export interface DashboardAppearance {
  background: string;
  gridBackground: string;
  canvas?: DashboardCanvas;
}

export interface DashboardResponse {
  id: string;
  name: string;
  meta: ResourceMeta;
  appearance: DashboardAppearance;
  layout: DashboardLayout;
  /** HEL-1457/HEL-1524: server-maintained layout compare-and-set version. Echo it as
   *  `expectedLayoutVersion` on a layout write to refuse a stale one. */
  layoutVersion: number;
  ownerId: string;
  /** HEL-907 evaluator-1 CR3 (V95): free-form grouping tag, HEL-366's
   *  existing convention extended to dashboards. Omitted on the wire when
   *  unset (spray-json drops `Option = None`) — read as `tag ?? null`. */
  tag?: string | null;
  /** HEL-1646: emitted only by the list route (`list_dashboards`); true when the dashboard has at least one
   *  output panel bound to an Output. Absent on every other single-dashboard response. */
  hasPipelineFedPanels?: boolean;
  /** HEL-1773/HEL-1785: the caller's role on the dashboard. helio-mcp lists with `include=shared`, so a dashboard shared
   *  with the caller appears with `editor` or `viewer`; a `viewer` dashboard is read-only (writes get the server's 403). */
  accessRole?: "owner" | "editor" | "viewer";
}

/** One panel as serialized in a dashboard export snapshot. `config` is a typed
 *  payload whose shape is keyed by `type` (chart/metric/table/…); passed through. */
export interface SnapshotPanelEntry {
  snapshotId: string;
  /** HEL-368: stable, non-remapped real panel id (additive; absent on
   *  exports captured before this field existed). Prefer this over
   *  `snapshotId` for programmatic identification. */
  id?: string;
  title: string;
  type: string;
  appearance: Record<string, unknown>;
  config: unknown;
}

export interface DashboardSnapshot {
  version: number;
  dashboard: {
    name: string;
    appearance: Record<string, unknown>;
    layout: DashboardLayout;
  };
  panels: SnapshotPanelEntry[];
}
