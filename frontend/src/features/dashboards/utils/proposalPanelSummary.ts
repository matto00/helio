// HEL-2042 D3: how both dashboard reviews (the dashboard review and the combined review's dashboard half) turn a
// proposal panel into summary rows. A subtraction: every field is shown EXCEPT the inert nine, `title`, `type`,
// `layout` and the bound `outputId` (each has its own row or control).
import { summaryFields, type NameIndex, type SummaryRow } from "../../../shared/resourceNames";
import type { ProposalPanel, ProposalPanelLayout } from "../types/proposal";
import { INERT_PROPOSAL_PANEL_FIELDS } from "../types/proposalInertFields";

const OWN_ROW_FIELDS = ["title", "type", "layout", "outputId", "config"] as const;
const OMITTED: readonly string[] = [...INERT_PROPOSAL_PANEL_FIELDS, ...OWN_ROW_FIELDS];
// The passthrough config's keys go through the same filter; its `outputId` is inert (the flat `outputId` wins).
const OMITTED_IN_CONFIG: readonly string[] = [...INERT_PROPOSAL_PANEL_FIELDS, "outputId"];

/** The summary rows of one proposed panel: applied extras (content, url, controls, a form's dataset, passthrough config
 *  entries), never an inert or bookkeeping field and never a raw id. */
export function panelSummaryRows(panel: ProposalPanel, index: NameIndex): SummaryRow[] {
  return [
    ...summaryFields(panel, { index, omit: OMITTED }),
    ...summaryFields(panel.config, { index, omit: OMITTED_IN_CONFIG }),
  ];
}

/** "Column 1, row 1 · 6 × 4": the 0-based grid offset as 1-based words. */
export function layoutWords(layout: ProposalPanelLayout): string {
  return `Column ${layout.x + 1}, row ${layout.y + 1} · ${layout.w} × ${layout.h}`;
}
