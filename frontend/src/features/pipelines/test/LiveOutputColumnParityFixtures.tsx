import { renderWithStore } from "../../../test/renderWithStore";
import { defaultPanelAppearance } from "../../../theme/appearance";
import { OutputPanelContent } from "../../panels/ui/OutputPanelContent";
import { recordsToPanelRows } from "../../panels/ui/outputRenderInputs";
import { evaluatePipeline, int, type Frame } from "../evaluator";
import type { Output } from "../types/output";

export const captured: Record<string, unknown>[] = [];

export const SCHEMA = [
  { name: "date", type: "string" },
  { name: "region", type: "string" },
  { name: "amount", type: "integer" },
  { name: "double_amount", type: "float" },
];

/** The real evaluator: a filter then a compute over a 6-row root. */
export function evaluated(): Frame {
  const root: Frame = [
    { date: "2026-01-01", region: "east", amount: int(10) },
    { date: "2026-01-02", region: "west", amount: int(4) },
    { date: "2026-01-03", region: "east", amount: int(30) },
    { date: "2026-01-04", region: "west", amount: int(20) },
    { date: "2026-01-05", region: "north", amount: int(8) },
    { date: "2026-01-06", region: "east", amount: int(2) },
  ];
  const walk = evaluatePipeline(
    [
      {
        id: "f",
        kind: "filter",
        parentStepId: null,
        rootId: "r",
        position: 0,
        enabled: true,
        config: {
          combinator: "and",
          conditions: [{ field: "amount", operator: ">=", value: "5" }],
        },
      },
      {
        id: "c",
        kind: "compute",
        parentStepId: "f",
        rootId: "r",
        position: 0,
        enabled: true,
        config: { column: "double_amount", expression: "$amount * 2", type: "float" },
      },
    ],
    [{ rootId: "r", rows: root }],
  );
  const node = walk.nodes.get("c");
  if (node?.status !== "ok") throw new Error(`fixture did not evaluate: ${JSON.stringify(node)}`);
  return node.rows;
}

export const output = (kind: string, config: Record<string, unknown>): Output => ({
  id: "o1",
  pipelineId: "p1",
  ownerId: "u",
  name: "Out",
  kind,
  config,
  schema: SCHEMA,
  createdAt: "",
  updatedAt: "",
});

export function renderSaved(o: Output, records: Record<string, unknown>[]) {
  const { headers, rawRows } = recordsToPanelRows(records);
  return renderWithStore(
    <OutputPanelContent
      panelId="panel-1"
      outputId={o.id}
      appearance={defaultPanelAppearance}
      output={o}
      rawRows={rawRows}
      headers={headers}
      paginationRows={records}
      rowsTruncated={false}
      crossFilterMode="client-fallback"
      viewerFilterActive={false}
    />,
  );
}

export const METRIC = {
  fieldMapping: {},
  aggregation: { value: "amount", agg: "sum" },
  label: "Total",
};
export const metricText = () =>
  document.querySelector(".panel-content__metric-value")?.textContent ?? null;
