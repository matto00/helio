/**
 * Panel request/response shapes, output controls and the dashboard-proposal panel shapes.
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

import type { DashboardAppearance, ResourceMeta } from "./dashboards.js";

/** `PATCH /api/panels/:id` request body — mirrors the backend's
 *  `UpdatePanelRequest` (`PanelProtocol.scala`). `title`/`type`/`config`/
 *  `appearance` are each independently optional: an omitted field leaves it
 *  unchanged server-side (`PanelServiceHelpers.resolvePatch`). `title`, when
 *  supplied, is trimmed and rejected (400) if blank. `type`, when supplied,
 *  must match the panel's stored `kind` — a mismatch is rejected (400, a
 *  panel's kind is immutable); a match is a harmless no-op. `appearance` is a
 *  genuine per-field partial merge (HEL-362) — absent keeps the stored value,
 *  explicit `null` clears it. `config`, when provided, is decoded server-side
 *  against the panel's EXISTING stored `type` (`PanelConfigCodec.
 *  applyConfigPatch`) as the SAME per-field partial-merge convention as
 *  `appearance` — NOT a wholesale replace like `UpdateDataTypeRequest`'s
 *  `fields`/`computedFields`. This interface is the already-parsed shape the
 *  tool builds a JSON body from; see `updateSchemas.ts`'s
 *  `buildUpdatePanelBody`. */
export interface UpdatePanelRequest {
  title?: string;
  type?: string;
  config?: Record<string, unknown>;
  appearance?: Record<string, unknown>;
}

/** A panel as returned by `POST /api/panels` / `PATCH /api/panels/:id`.
 *  `config` shape is keyed by `type`; passed through. */
export interface PanelResponse {
  id: string;
  dashboardId: string;
  title: string;
  type: string;
  meta: ResourceMeta;
  appearance: Record<string, unknown>;
  ownerId: string;
  config: unknown;
  dataAsOf: string | null;
  /** HEL-1525: the dashboard's layout version after this create; HEL-1768: the pack's when sized. */
  layoutVersion?: number;
}

/** Per-panel grid placement in a proposal (optional). */
export interface ProposalPanelLayout {
  x: number;
  y: number;
  w: number;
  h: number;
}

/** One proposed panel. No ids — an `output`-kind panel's `outputId`
 *  (kept under that name for wire stability, HEL-907) is really an Output
 *  id. Matches dashboard-proposal.schema.json.
 *
 *  HEL-904 retired the metric/chart/table/collection/timeline panel kinds
 *  outright — `type` is one of text/markdown/image/output/divider now.
 *  `aggregation`/`chartType`/`xAxisLabel`/`yAxisLabel`/
 *  `seriesColors`/`label`/`unit`/`sort` are LEGACY fields kept on the wire
 *  shape for schema stability only (`dashboard-proposal.schema.json`'s own
 *  field descriptions: "decoded but never applied") — none of them do
 *  anything anymore; the concepts they used to carry (fieldMapping,
 *  aggregation, per-kind viz options) now live on the Output itself, not on
 *  the placement. `fieldMapping` is likewise not meaningful for an
 *  `output`-kind panel (an Output's own `schema` is already the grounding
 *  source) or for text/markdown (which carry no data binding of any kind).
 *
 *  `config` (HEL-316) is a generic passthrough merged over the config
 *  derived from the flat fields above, then decoded by the same
 *  panel-create path place_outputs/create_content_panel uses. An
 *  `output`-kind panel's flat `outputId` always stays authoritative over
 *  `config`; a text/markdown panel's `config.outputId` is silently
 *  inert, NOT a real binding attempt (the data-bound "Source mode" those
 *  kinds used to support was removed outright by HEL-904 task 4.1). */
export interface MetricAggregationSpec {
  value: string;
  agg: "count" | "sum" | "avg" | "min" | "max";
}

/** Legacy, decoded-but-never-applied wire shape (see `ProposalPanel`'s own
 *  doc) — kept for schema stability only; the chart panel kind it targeted
 *  was retired by HEL-904. */
export interface ChartAggregationSpec {
  groupBy: string;
  agg: "count" | "sum" | "avg" | "min" | "max";
  yField: string;
}

/** The four output-panel control kinds (HEL-1189). */
export type OutputControlKind = "date-range" | "dropdown" | "numeric-range" | "text";

/** One control persisted on an output panel's `config.controls`. `id` is client-minted. */
export interface OutputControl {
  id: string;
  kind: OutputControlKind;
  column: string;
  label: string;
  defaultValue?: unknown;
}

/** A control as a proposal declares it (HEL-1193): `id` minted at apply when absent, `label`
 *  defaults to the column. */
export interface ProposalControl {
  id?: string;
  kind: OutputControlKind;
  column: string;
  label?: string;
  defaultValue?: unknown;
}

/** `GET /api/outputs/:id/filter-capabilities` (HEL-1188 + HEL-1193's `controlKinds`). */
export interface OutputFilterCapabilityColumn {
  column: string;
  operators: string[];
  controlKinds: OutputControlKind[];
}
export interface OutputFilterCapabilitiesResponse {
  columns: OutputFilterCapabilityColumn[];
}

export interface ProposalPanel {
  title: string;
  type: string;
  outputId?: string;
  /** `form` panels only (HEL-1148): the caller-owned `dataset` source the form appends rows to.
   *  Authoritative over `config.dataSourceId`; required on a `form`, rejected on any other kind. */
  dataSourceId?: string;
  /** @deprecated Ignored when the proposal is applied: set it on the Output's config instead (HEL-1440). */
  fieldMapping?: Record<string, string>;
  /** @deprecated Ignored when the proposal is applied: set it on the Output's config instead (HEL-1440). */
  aggregation?: MetricAggregationSpec | ChartAggregationSpec;
  content?: string;
  url?: string;
  orientation?: string;
  chartType?: string;
  xAxisLabel?: string;
  yAxisLabel?: string;
  seriesColors?: string[];
  /** @deprecated Ignored when the proposal is applied: set it on the Output's config instead (HEL-1440). */
  label?: string;
  /** @deprecated Ignored when the proposal is applied: set it on the Output's config instead (HEL-1440). */
  unit?: string;
  /**
   * Timeline event ordering (HEL-321).
   * @deprecated Ignored when the proposal is applied (HEL-904 retired the timeline panel kind; HEL-2043).
   */
  sort?: "asc" | "desc";
  layout?: ProposalPanelLayout;
  config?: Record<string, unknown>;
  /** Output panels only (HEL-1193); rejected at propose time when the column/kind is ineligible. */
  controls?: ProposalControl[];
}

/** A dashboard proposal — the shared Proposal → Review → Apply artifact. */
export interface DashboardProposal {
  dashboardName: string;
  panels: ProposalPanel[];
  /** HEL-2084: the new dashboard's background; both colours required, canvas optional. Absent for a plain dashboard. */
  appearance?: DashboardAppearance;
}
