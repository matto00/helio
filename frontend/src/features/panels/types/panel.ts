//
// Mirrors the backend `domain/panels/*Panel.scala` ADT and the wire
// `{ type, config }` shape emitted by `PanelResponse.fromDomain` /
// `PanelConfigCodec.encodeConfig`.
//
// HEL-909 (P1.6): the "bound trio" (metric/chart/table) plus
// collection/timeline panel kinds are retired. A placement now carries only
// `outputId` — everything the old bound configs carried (`fieldMapping`,
// `aggregation`, `chartOptions`, `columnWidths`/`density`/`columnOrder`,
// `timelineOptions`, `metricId`, `label`/`unit`) lives on the fetched Output
// itself (`GET /api/outputs/:id`, `outputConfigTypes.ts`), not on the
// placement record. Rendering an output panel requires fetching the Output
// separately (see `OutputPreviewPane.tsx` for the established fetch/render
// pattern) — an `OutputPanel` alone does not carry enough to render.
//
// Every consumer that needs subtype-specific data MUST narrow on
// `panel.type` (or use a helper from `panelNarrowing.ts`) before reading
// `panel.config`.

import type { DeniedPipelineResponse } from "../../sources/types/dataSource";
import type { ResourceMeta } from "../../../types/models";
import type { DashboardLayout } from "../../dashboards/types/dashboard";
import type { OutputKind } from "../../pipelines/types/output";
import type { PanelAppearance } from "./panelChart";
import type {
  DividerPanelConfig,
  FormPanelConfig,
  GroupPanelConfig,
  ImagePanelConfig,
  MarkdownPanelConfig,
  OutputPanelConfig,
  PanelKind,
  TextPanelConfig,
  PanelConfig,
} from "./panelConfigs";

// The type groups moved to sibling modules (file-length split); every name stays importable from here.
export type {
  AggFn,
  BarChartOptions,
  ChartAggregation,
  ChartAppearance,
  ChartAxisLabel,
  ChartAxisLabels,
  ChartLegend,
  ChartTooltip,
  ChartTypeOptionsMap,
  HistogramChartOptions,
  LineChartOptions,
  MetricAggregation,
  PanelAppearance,
  PieChartOptions,
  ScatterChartOptions,
} from "./panelChart";
export type {
  DividerOrientation,
  DividerPanelConfig,
  FormFieldControl,
  FormFieldSpec,
  FormPanelConfig,
  FormSubmitSpec,
  GroupArrangement,
  GroupMember,
  GroupPanelConfig,
  GroupRole,
  ImageFit,
  ImagePanelConfig,
  MarkdownPanelConfig,
  OutputControlDateRangeValue,
  OutputControlDefaultValue,
  OutputControlKind,
  OutputControlNumericRangeValue,
  OutputControlSpec,
  OutputPanelConfig,
  PanelConfig,
  PanelKind,
  TextPanelConfig,
} from "./panelConfigs";
export type {
  CrossFilterEq,
  PanelFetchError,
  PanelLastQuery,
  PanelPaginationState,
  SelectionDescriptor,
} from "./panelFetchState";

//
// Common fields live on `PanelBase`; each variant adds `kind` + typed
// `config`. `refreshInterval` is a frontend-only field that the backend
// silently ignores on PATCH (no schema or column exists for it); it is
// preserved here so the `usePanelPolling` hook keeps working until CS3
// removes it. It is `null` for any panel hydrated from the backend.

/** `POST /api/panels/:id/submit`'s success body (HEL-1784): the row-write shape, except a row's `seq` is present only when
 *  the submitter is the form's owner. No client code reads `seq` from it. */
export interface FormSubmitResponse {
  rows: Array<{ id: string; seq?: number; updatedAt: string }>;
  updatedAt: string;
  deniedPipelines: DeniedPipelineResponse[];
}

interface PanelBase {
  id: string;
  dashboardId: string;
  title: string;
  meta: ResourceMeta;
  appearance: PanelAppearance;
  ownerId?: string;
  /** HEL-1863, read time only (the panel-list read): `removed` when the bound Output's creator no longer has edit
   *  standing on the dashboard and the Output's pipeline, so the server withholds the Output. Never sent on a write. */
  outputAccess?: "removed";
  /** Frontend-only polling interval; not persisted by the backend. */
  refreshInterval?: number | null;
  /** Decision-15 server-owned default grid placement (HEL-909) — present
   *  only on the `POST /api/panels` response for a newly placed `output`
   *  panel; absent everywhere else (layout otherwise lives on the
   *  dashboard's own `layout` field, not re-echoed per panel). */
  layout?: { x: number; y: number; w: number; h: number };
  /** Authoritative per-breakpoint placement of a newly created Output panel (HEL-1071), the item the
   *  server stored in each breakpoint. `layout` above is the lg item, kept for compatibility. */
  layouts?: Record<"lg" | "md" | "sm" | "xs", { x: number; y: number; w: number; h: number }>;
  /** HEL-1525: the dashboard's layout version right after the create/duplicate placement committed; present
   *  only on those two responses. The client adopts it only when it is exactly one past its own store version. */
  layoutVersion?: number;
  /** HEL-2028: present on a `group` create and a group PATCH that changes membership: the dashboard's whole stored
   *  layout and version after members left or returned to the grid. Absent everywhere else. */
  dashboardLayout?: { layout: DashboardLayout; layoutVersion: number };
  /** HEL-2028: non-blocking notes on a group write (for example two heroes). Absent when there are none. */
  warnings?: string[];
}

export interface OutputPanel extends PanelBase {
  type: "output";
  config: OutputPanelConfig;
  /** HEL-2048, read time only: the bound Output's kind, on a live Output panel of the panel-list read. Absent on a
   *  removed panel, an unbound one and every other route; never sent on writes. */
  outputKind?: OutputKind;
}

export interface TextPanel extends PanelBase {
  type: "text";
  config: TextPanelConfig;
}

export interface MarkdownPanel extends PanelBase {
  type: "markdown";
  config: MarkdownPanelConfig;
}

export interface ImagePanel extends PanelBase {
  type: "image";
  config: ImagePanelConfig;
}

export interface DividerPanel extends PanelBase {
  type: "divider";
  config: DividerPanelConfig;
}

export interface FormPanel extends PanelBase {
  type: "form";
  config: FormPanelConfig;
}

export interface GroupPanel extends PanelBase {
  type: "group";
  config: GroupPanelConfig;
}

export type Panel =
  | OutputPanel
  | TextPanel
  | MarkdownPanel
  | ImagePanel
  | DividerPanel
  | FormPanel
  | GroupPanel;

// Legacy alias — `PanelType` was the discriminator string literal union under
// the pre-HEL-909 shape. Same set as `PanelKind`; kept as an alias so
// existing consumers need not rename their type-only imports.
export type PanelType = PanelKind;

//
// Used by `panelPayloads.ts` to build a typed `config` for create requests
// when the caller supplies no subtype-specific configuration.

export const emptyOutputConfig = (): OutputPanelConfig => ({
  outputId: "",
  controls: [],
});

export const emptyTextConfig = (): TextPanelConfig => ({
  content: "",
});

export const emptyMarkdownConfig = (): MarkdownPanelConfig => ({
  content: "",
});

export const emptyImageConfig = (): ImagePanelConfig => ({
  imageUrl: "",
  imageFit: "contain",
});

export const emptyDividerConfig = (): DividerPanelConfig => ({
  orientation: "horizontal",
});

export const emptyFormConfig = (): FormPanelConfig => ({
  dataSourceId: "",
  fields: [],
  submit: { writeMode: "append" },
});

export const emptyGroupConfig = (): GroupPanelConfig => ({
  members: [],
  arrangement: "auto",
});

// HEL-1087 design.md D2/D5 — the wire shapes for `POST /api/panels/:id/submit`.

/** Request body — `values` and the optional `submitKey` are the only recognized keys (backend `FormSubmitRequest`).
 *  `submitKey` (HEL-1175) is a client-minted UUID: a same-key re-send appends nothing and replays the original row. */
export interface FormSubmitRequest {
  values: Record<string, unknown>;
  submitKey?: string;
}

/** One field-level validation failure on the wire (backend `FieldValidationError`). */
export interface FieldValidationError {
  field: string;
  reason: string;
}

export function emptyConfigForKind(kind: PanelKind): PanelConfig {
  switch (kind) {
    case "output":
      return emptyOutputConfig();
    case "text":
      return emptyTextConfig();
    case "markdown":
      return emptyMarkdownConfig();
    case "image":
      return emptyImageConfig();
    case "divider":
      return emptyDividerConfig();
    case "form":
      return emptyFormConfig();
    case "group":
      return emptyGroupConfig();
  }
}

/** A partial appearance patch (`panel-appearance-patch.schema.json`): an omitted key keeps the stored value. */
export type PanelAppearancePatch = Partial<PanelAppearance>;

export interface PanelUpdateFields {
  title?: string;
  appearance?: PanelAppearancePatch;
  type?: PanelKind;
}

export type MappedPanelData = Record<string, string>;

/** Batch update entry mirrors `PATCH /api/panels/batch` wire shape:
 *  `{ id, title?, appearance?, kind?, config? }` where `config` (when
 *  present) carries a typed patch determined by `kind`. */
export interface PanelBatchItem {
  id: string;
  title?: string;
  appearance?: PanelAppearancePatch;
  type?: string;
  config?: Record<string, unknown>;
}

export interface UpdatePanelsBatchRequest {
  fields: string[];
  panels: PanelBatchItem[];
}

export interface UpdatePanelsBatchResponse {
  panels: Panel[];
}
