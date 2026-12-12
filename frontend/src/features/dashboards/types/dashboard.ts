// Dashboard domain types — extracted from `types/models.ts` as part of CS4
// cycle 1 to colocate types with their feature folder.

import type { Panel } from "../../panels/types/panel";
import type { ResourceMeta } from "../../../types/models";

export const GRADIENT_DIRECTIONS = [
  "to-bottom",
  "to-right",
  "to-bottom-right",
  "to-top-right",
  "radial",
] as const;
export type GradientDirection = (typeof GRADIENT_DIRECTIONS)[number];

export const CANVAS_TEXTURES = ["grain", "paper"] as const;
export type CanvasTexture = (typeof CANVAS_TEXTURES)[number];

/** HEL-2029: the optional canvas of a dashboard appearance, painted instead of the flat colours when present. A gradient
 *  has 2 or 3 `#rrggbb` stops (the first is the centre of a radial one). Absent (never `null`) means none. */
export const CANVAS_IMAGE_FITS = ["cover", "contain"] as const;
export type CanvasImageFit = (typeof CANVAS_IMAGE_FITS)[number];

/** HEL-2083: an uploaded image, by the bare canonical lowercase UUID of its upload (never a URL). */
export type DashboardCanvas =
  | { kind: "gradient"; stops: string[]; direction: GradientDirection }
  | { kind: "texture"; texture: CanvasTexture }
  | { kind: "image"; uploadId: string; fit: CanvasImageFit };

export interface DashboardAppearance {
  background: string;
  gridBackground: string;
  canvas?: DashboardCanvas;
}

/** HEL-2029 D6: the share view's only appearance projection (`GET /api/dashboards/:id/panels`). */
export interface DashboardBackground {
  color: string;
  gridColor: string;
  canvas?: DashboardCanvas;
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

export interface Dashboard {
  id: string;
  name: string;
  meta: ResourceMeta;
  appearance: DashboardAppearance;
  layout: DashboardLayout;
  /** The owner's user id (always on the wire from the server; optional in the type only so the many
   *  hand-built test fixtures need not carry it). Ownership is enforced server-side; the client uses
   *  this only to avoid requests an owner-only endpoint would refuse, and treats absent as not-owner. */
  ownerId?: string;
  /** HEL-1457: the server bumps this whenever the stored layout changes. A layout save echoes it back as
   *  `expectedLayoutVersion` (see `useLayoutSave`); optional in the type only for hand-built fixtures, and an
   *  absent value (an older server) means the save carries no precondition. */
  layoutVersion?: number;
  /** HEL-1646: true when the dashboard has at least one output panel bound to an Output. Emitted by the list
   *  route only (other responses omit it), kept across those replacements by `withKnownFlag` and refreshed from
   *  settled panels (`dashboardPipelineFedObserved`). The phone skeleton reads it to reserve the refreshed-line slot
   *  before the panels load; `undefined` means unknown (no slot). */
  hasPipelineFedPanels?: boolean;
  /** HEL-1773: the caller's role on this dashboard. The list route always sends it; create/duplicate/repair send
   *  `owner`; other responses omit it and the store keeps the role it already holds (`withKnownFlag`). Never read
   *  directly in the shell: use `selectDashboardAccessRole` (dashboardAccess.ts), which fails closed when absent. */
  accessRole?: DashboardAccessRole;
}

export type DashboardAccessRole = "owner" | "editor" | "viewer";

export interface DuplicateDashboardResponse {
  dashboard: Dashboard;
  panels: Panel[];
}

/** Snapshot entry mirrors the CS2c-3c wire shape: `type` discriminator +
 *  typed `config`. Specific config fields are determined by `type` and match
 *  the backend per-subtype `*PanelConfig` shapes; the FE keeps `config`
 *  loosely typed because snapshot round-trips don't depend on subtype
 *  narrowing on the frontend. */
export interface DashboardSnapshotPanelEntry {
  snapshotId: string;
  /** HEL-368: stable, non-remapped real panel id (additive; absent on
   *  exports captured before this field existed). */
  id?: string;
  title: string;
  type: string;
  appearance: {
    background?: string;
    color?: string;
    transparency?: number;
  };
  config?: Record<string, unknown>;
}

export interface DashboardSnapshotDashboardEntry {
  name: string;
  appearance: {
    background?: string;
    gridBackground?: string;
  };
  layout: DashboardLayout;
}

export interface DashboardSnapshot {
  version: number;
  dashboard: DashboardSnapshotDashboardEntry;
  panels: DashboardSnapshotPanelEntry[];
}

export interface DashboardUpdatePayload {
  name?: string;
  appearance?: DashboardAppearance;
  layout?: DashboardLayout;
}

export interface UpdateDashboardBatchRequest {
  fields: string[];
  dashboard: DashboardUpdatePayload;
}
