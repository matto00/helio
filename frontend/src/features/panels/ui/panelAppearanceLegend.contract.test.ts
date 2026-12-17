import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import Ajv2020 from "ajv/dist/2020";

import type { ChartAppearance } from "../types/panel";
import { CHART_GRID_EDGE_INSET_PX } from "./compactChartMetrics";
import { buildDefault, gridOf, legendOf } from "./defaultChartRendering.testSupport";

// HEL-1566 D8 seam. The fixtures under `shared-test-fixtures/panel-appearance-legend/` are asserted by the backend spec
// PanelLegendSeamSpec to be exactly what the real routes store and return for a chart written with and without a legend.
// Here the same files are validated against the committed schema (the schema-drift check never sees ChartAppearance) and
// fed through the chart option builder, so `legend` going back into `required`, or the client dropping an absent legend,
// fails one of the two.

const root = resolve(__dirname, "../../../../..");
const readJson = (p: string): unknown => JSON.parse(readFileSync(resolve(root, p), "utf8"));
const fixture = (name: string) =>
  readJson(`shared-test-fixtures/panel-appearance-legend/${name}`) as { chart: ChartAppearance };

const ajv = new Ajv2020({ allErrors: true, validateFormats: false });
const validate = ajv.compile(readJson("schemas/panels/panel-appearance.schema.json") as object);
const NAMES = ["a", "b", "c"];

describe("a stored chart appearance without a legend (panel-appearance.schema.json)", () => {
  it("validates against the schema", () => {
    const stored = fixture("without-legend.json");
    expect(validate(stored)).toBe(true);
    expect(stored.chart).not.toHaveProperty("legend");
  });

  it("validates when the stored chart carries a legend too", () => {
    expect(validate(fixture("with-legend.json"))).toBe(true);
  });

  it("renders the automatic legend: none on a single series, and no room reserved for one", () => {
    const { chart } = fixture("without-legend.json");
    const option = buildDefault(NAMES, { chart: { ...chart, legend: undefined } });
    expect(legendOf(option).show).toBe(false);
    expect(gridOf(option).top).toBe(CHART_GRID_EDGE_INSET_PX);
  });

  it("keeps a stored legend on a single series", () => {
    const { chart } = fixture("with-legend.json");
    expect(legendOf(buildDefault(NAMES, { chart })).show).toBe(true);
  });
});
