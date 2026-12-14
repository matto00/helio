// HEL-2042 D3: the one rule both dashboard reviews use to turn a proposal panel into summary rows.
import { createNameIndex, EMPTY_NAME_INDEX } from "../../../shared/resourceNames";
import { INERT_PROPOSAL_PANEL_FIELDS } from "../types/proposalInertFields";
import { layoutWords, panelSummaryRows } from "./proposalPanelSummary";

describe("INERT_PROPOSAL_PANEL_FIELDS", () => {
  it("is exactly the nine fields the schema marks deprecated or legacy-never-applied", () => {
    expect([...INERT_PROPOSAL_PANEL_FIELDS].sort()).toEqual(
      [
        "aggregation",
        "chartType",
        "fieldMapping",
        "label",
        "seriesColors",
        "sort",
        "unit",
        "xAxisLabel",
        "yAxisLabel",
      ].sort(),
    );
  });
});

describe("layoutWords", () => {
  it("reads the 0-based x/y as a 1-based column and row", () => {
    expect(layoutWords({ x: 0, y: 0, w: 6, h: 4 })).toBe("Column 1, row 1 · 6 × 4");
    expect(layoutWords({ x: 5, y: 2, w: 3, h: 3 })).toBe("Column 6, row 3 · 3 × 3");
  });
});

describe("panelSummaryRows", () => {
  it("omits title, type, layout, the bound outputId and every inert field", () => {
    const rows = panelSummaryRows(
      {
        title: "T",
        type: "output",
        outputId: "dt-x-1234567",
        layout: { x: 0, y: 0, w: 1, h: 1 },
        fieldMapping: { a: "b" },
        aggregation: { fn: "sum" },
        label: "L",
        unit: "U",
        chartType: "bar",
        xAxisLabel: "X",
        yAxisLabel: "Y",
        seriesColors: ["red"],
        sort: "asc",
      } as never,
      EMPTY_NAME_INDEX,
    );
    expect(rows).toEqual([]);
  });

  it("omits a passthrough config.outputId (the flat outputId wins) and inert keys inside config", () => {
    const rows = panelSummaryRows(
      {
        title: "T",
        type: "output",
        outputId: "dt-x-1234567",
        config: { outputId: "dt-other-9999999", chartType: "pie", note: "kept" },
      } as never,
      EMPTY_NAME_INDEX,
    );
    expect(rows.map((r) => r.value)).toEqual(["kept"]);
  });

  it("shows applied extras, naming a form's dataset through the index", () => {
    const rows = panelSummaryRows(
      { title: "F", type: "form", dataSourceId: "ds-1", content: "Hi" } as never,
      createNameIndex([{ id: "ds-1", kind: "dataSource", name: "Signups" }]),
    );
    expect(rows.find((r) => r.key === "dataSourceId")?.value).toBe("the Signups data source");
    expect(rows.find((r) => r.key === "content")?.value).toBe("Hi");
  });
});
