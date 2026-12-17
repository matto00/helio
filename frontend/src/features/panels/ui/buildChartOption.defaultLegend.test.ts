import { defaultChartAppearance } from "../../../theme/appearance";
import { CHART_GRID_EDGE_INSET_PX, CHART_LEGEND_CLEARANCE_PX } from "./compactChartMetrics";
import { buildDefault, ENDPOINTS, gridOf, legendOf } from "./defaultChartRendering.testSupport";
import { HEADERS, rowsOf } from "./defaultChartRendering.testSupport";

// HEL-1566 D1/D2 -- no stored legend setting + at most one drawn series = no legend and no room reserved for one.

const WITH_LEGEND_TOP = CHART_GRID_EDGE_INSET_PX + CHART_LEGEND_CLEARANCE_PX;
const NAMES = ["a", "b", "c"];

describe("automatic legend (HEL-1566)", () => {
  it.each(["line", "bar", "scatter", "histogram"] as const)(
    "a single-series %s with no stored legend shows no legend and reserves no room",
    (chartType) => {
      const option = buildDefault(NAMES, {
        chartType,
        fieldMapping:
          chartType === "histogram" ? { xAxis: "count" } : { xAxis: "name", yAxis: "count" },
      });
      expect(legendOf(option).show).toBe(false);
      expect(gridOf(option).top).toBe(CHART_GRID_EDGE_INSET_PX);
    },
  );

  it("a heatmap (one series) shows no legend", () => {
    const option = buildDefault(NAMES, {
      chartType: "heatmap",
      rawRows: [
        ["a", "1", "x"],
        ["b", "2", "y"],
      ],
      fieldMapping: { xAxis: "name", yAxis: "count", series: "other" },
    });
    expect(legendOf(option).show).toBe(false);
  });

  it("a chart that draws several series keeps its legend at the top", () => {
    const option = buildDefault(NAMES, {
      chartType: "line",
      rawRows: [
        ["a", "1", "x"],
        ["a", "2", "y"],
        ["b", "3", "x"],
        ["b", "4", "y"],
      ],
      fieldMapping: { xAxis: "name", yAxis: "count", series: "other" },
    });
    expect(legendOf(option).show).toBe(true);
    expect(gridOf(option).top).toBe(WITH_LEGEND_TOP);
  });

  it("the vs overlay makes a second series, so the legend comes back with room for it", () => {
    const overlay = { label: "vs prev", points: [["a", 3]] as Array<[string, number]> };
    const option = buildDefault(NAMES, { chartType: "line", overlay });
    expect(legendOf(option).show).toBe(true);
    expect(gridOf(option).top).toBe(WITH_LEGEND_TOP);
  });

  it("a stored legend equal to the default is honoured on a single series", () => {
    const option = buildDefault(NAMES, {
      chartType: "line",
      chart: { legend: { show: true, position: "top" } },
    });
    expect(legendOf(option).show).toBe(true);
    expect(gridOf(option).top).toBe(WITH_LEGEND_TOP);
  });

  it("a stored legend with show: false stays hidden, and a stored bottom legend keeps its side", () => {
    expect(
      legendOf(buildDefault(NAMES, { chart: { legend: { show: false, position: "top" } } })).show,
    ).toBe(false);
    const bottom = buildDefault(NAMES, { chart: { legend: { show: true, position: "bottom" } } });
    expect(legendOf(bottom).show).toBe(true);
  });

  it("a pie keeps its legend: it names the slices", () => {
    const option = buildDefault(NAMES, { chartType: "pie" });
    expect(legendOf(option).show).toBe(true);
  });

  it("the render-time default carries no legend, so the stored one is the only way to ask for it", () => {
    expect(defaultChartAppearance.legend).toBeUndefined();
  });

  it("a compact single-series chart still hides it and a compact overlay keeps the legend", () => {
    const plain = buildDefault(ENDPOINTS, { effectiveCompact: true });
    expect(legendOf(plain).show).toBe(false);
    const overlay = {
      label: "vs prev",
      points: [["POST /checkout", 3]] as Array<[string, number]>,
    };
    const withOverlay = buildDefault(ENDPOINTS, {
      chartType: "line",
      effectiveCompact: true,
      overlay,
      rawRows: rowsOf(ENDPOINTS),
      headers: HEADERS,
    });
    expect(legendOf(withOverlay).show).toBe(true);
  });
});
