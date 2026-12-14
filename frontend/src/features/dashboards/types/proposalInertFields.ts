/** HEL-2042 D3: the proposal panel fields the apply path never reads, so a review never shows them. The four the schema
 *  marks `deprecated` (HEL-1440) plus the five legacy chart/timeline fields it decodes but never applies. Mirrors
 *  schemas/dashboards/dashboard-proposal.schema.json; the one list both dashboard reviews use. */
export const INERT_PROPOSAL_PANEL_FIELDS = [
  "fieldMapping",
  "aggregation",
  "label",
  "unit",
  "chartType",
  "xAxisLabel",
  "yAxisLabel",
  "seriesColors",
  "sort",
] as const;
