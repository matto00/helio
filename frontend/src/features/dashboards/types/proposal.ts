import type { Dashboard, DashboardAppearance } from "./dashboard";
import type { Panel } from "../../panels/types/panel";

/** Per-panel grid placement in a proposal (optional). */
export interface ProposalPanelLayout {
  x: number;
  y: number;
  w: number;
  h: number;
}

/** One proposed panel. No ids are minted until the proposal is applied. An
 *  `output` panel references an existing Output by `outputId`; its data
 *  configuration lives on the Output's `config`, not here. Mirrors
 *  schemas/dashboards/dashboard-proposal.schema.json.
 *
 *  `content`/`url`/`orientation` seed the initial config of text/markdown,
 *  image, and divider panels respectively (applied at create time).
 *  `fieldMapping`, `label` and `unit` are deprecated and ignored (HEL-1440): the
 *  apply path never reads them, and so are the chart fields
 *  (`chartType`/`xAxisLabel`/`yAxisLabel`/`seriesColors`), which the backend
 *  decodes but never applies. They stay accepted so existing proposals still
 *  round-trip. */
export interface ProposalPanel {
  title: string;
  type: string;
  outputId?: string;
  /** `form` panels only (HEL-1148): the caller-owned `dataset` source the form appends rows to. */
  dataSourceId?: string;
  /** @deprecated Ignored on apply; set the mapping on the Output's `config` instead. */
  fieldMapping?: Record<string, string>;
  /** @deprecated Ignored on apply; set it on the Output's `config` instead. */
  aggregation?: Record<string, unknown>;
  content?: string;
  url?: string;
  orientation?: string;
  /** Legacy, decoded but never applied. */
  chartType?: string;
  /** Legacy, decoded but never applied. */
  xAxisLabel?: string;
  /** Legacy, decoded but never applied. */
  yAxisLabel?: string;
  /** Legacy, decoded but never applied. */
  seriesColors?: string[];
  /** @deprecated Ignored on apply; set it on the Output's `config` instead. */
  label?: string;
  /** @deprecated Ignored on apply; set it on the Output's `config` instead. */
  unit?: string;
  /** Legacy, decoded but never applied. */
  sort?: string;
  layout?: ProposalPanelLayout;
  /** Generic passthrough merged over the config derived from the flat fields (an `output` panel's `outputId` stays
   *  the flat field). */
  config?: Record<string, unknown>;
  /** Output panels only (HEL-1193). Validated by the same rule as the panel write path. */
  controls?: ProposalControl[];
}

/** One control declared on an output panel in a proposal; `id` is minted at apply when absent. */
export interface ProposalControl {
  id?: string;
  kind: "date-range" | "dropdown" | "numeric-range" | "text";
  column: string;
  label?: string;
  defaultValue?: unknown;
}

/** A dashboard proposal — the shared Proposal → Review → Apply artifact. */
export interface DashboardProposal {
  dashboardName: string;
  panels: ProposalPanel[];
  /** HEL-2084: the new dashboard's background (both colours, optional canvas); absent for a plain dashboard. */
  appearance?: DashboardAppearance;
}

/** Response from POST /api/dashboards/apply-proposal. */
export interface AppliedProposal {
  dashboard: Dashboard;
  panels: Panel[];
}
