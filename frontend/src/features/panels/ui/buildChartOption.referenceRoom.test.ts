import type { ReferenceMarks } from "../../../utils/referenceMarks";
import {
  CHART_GRID_EDGE_INSET_PX,
  CHART_LEGEND_CLEARANCE_PX,
  REFERENCE_LABEL_CLEARANCE_PX,
} from "./compactChartMetrics";
import { buildDefault, drawnLabels, gridOf, yAxisOf } from "./defaultChartRendering.testSupport";
import { splitCapFromRows, valueAxisLabelRows, valueAxisSplitCap } from "./valueAxisLabels";

// HEL-1566 D4/D5 -- a reference line's label sits above its line, so the plot needs room above it; on a short
// canvas that room (and a second label line) costs value labels rather than overprinting them.

const GOAL: ReferenceMarks = { lines: [{ value: 400, label: "Goal" }], bands: [] };
const NAMES = ["a", "b", "c", "d"];

describe("reference label room (HEL-1566 D4)", () => {
  it("raises the top inset to the label clearance when a line is drawn and no legend is", () => {
    const option = buildDefault(NAMES, { chartType: "line", referenceMarks: GOAL });
    expect(gridOf(option).top).toBe(REFERENCE_LABEL_CLEARANCE_PX);
  });

  it("keeps the legend's larger inset when a legend is shown", () => {
    const option = buildDefault(NAMES, {
      chartType: "line",
      referenceMarks: GOAL,
      chart: { legend: { show: true, position: "top" } },
    });
    expect(gridOf(option).top).toBe(CHART_GRID_EDGE_INSET_PX + CHART_LEGEND_CLEARANCE_PX);
  });

  it("applies in a compact chart too", () => {
    const option = buildDefault(NAMES, {
      chartType: "line",
      referenceMarks: GOAL,
      effectiveCompact: true,
    });
    expect(gridOf(option).top).toBe(REFERENCE_LABEL_CLEARANCE_PX);
  });

  it("is not applied without a line, for a band alone, or beside a horizontal bar", () => {
    const none = buildDefault(NAMES, { chartType: "line" });
    expect(gridOf(none).top).toBe(CHART_GRID_EDGE_INSET_PX);
    const band = buildDefault(NAMES, {
      chartType: "line",
      referenceMarks: { lines: [], bands: [{ from: 350, to: 400, label: "Zone" }] },
    });
    expect(gridOf(band).top).toBe(CHART_GRID_EDGE_INSET_PX);
    const horizontal = buildDefault(NAMES, {
      chartType: "bar",
      chartOptions: { bar: { orientation: "horizontal" } },
      referenceMarks: GOAL,
    });
    expect(gridOf(horizontal).top).toBe(CHART_GRID_EDGE_INSET_PX);
  });

  it("does not change the value axis range", () => {
    const withLine = yAxisOf(buildDefault(NAMES, { chartType: "line", referenceMarks: GOAL })) as {
      dataMax?: number;
    };
    expect(withLine.dataMax).toBe(400);
  });
});

describe("value-label rows on a short canvas (HEL-1566 D5)", () => {
  const splitOf = (o: ReturnType<typeof buildDefault>) =>
    (yAxisOf(o) as { splitNumber?: number }).splitNumber;

  it("with no extra, the cap equals the one derived from the height at every height", () => {
    for (let h = 1; h <= 200; h++) {
      expect(splitCapFromRows(valueAxisLabelRows(h))).toBe(valueAxisSplitCap(h));
    }
  });

  it("a 154px canvas with a line and two-line labels keeps ECharts' default split count", () => {
    const rows = valueAxisLabelRows(154);
    const option = buildDefault(["POST /checkout", "GET /feed"], {
      chartType: "bar",
      effectiveCompact: true,
      referenceMarks: GOAL,
      barLabelWidth: 480,
      valueAxisLabelRows: rows,
    });
    expect(splitOf(option)).toBeUndefined();
  });

  it("an 81px canvas gets a cap one row lower when the category labels take a second line", () => {
    const rows = valueAxisLabelRows(81);
    const plain = buildDefault(["a", "b"], { effectiveCompact: true, valueAxisLabelRows: rows });
    const wrapped = buildDefault(["POST /checkout", "GET /feed"], {
      effectiveCompact: true,
      valueAxisLabelRows: rows,
      barLabelWidth: 128,
    });
    expect(drawnLabels(wrapped).some((t) => t.includes("\n"))).toBe(true);
    expect(splitOf(wrapped)).toBe((splitOf(plain) as number) - 1);
  });

  it("an 81px canvas gets a cap one row lower than without the line", () => {
    const rows = valueAxisLabelRows(81);
    const without = buildDefault(NAMES, { effectiveCompact: true, valueAxisLabelRows: rows });
    const withLine = buildDefault(NAMES, {
      chartType: "line",
      effectiveCompact: true,
      referenceMarks: GOAL,
      valueAxisLabelRows: rows,
    });
    expect(splitOf(withLine)).toBe((splitOf(without) as number) - 1);
  });
});
