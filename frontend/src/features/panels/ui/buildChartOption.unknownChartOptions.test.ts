import { defaultChartAppearance } from "../../../theme/appearance";
import type { ChartThemeTokens } from "../../../utils/chartAppearance";
import type { ChartTypeOptionsMap, PanelAppearance } from "../types/panel";
import type { GroupedAggregate } from "../../../utils/aggregate";
import { buildChartOption } from "./buildChartOption";

// HEL-1951 GUARD (it passes before and after the change; it cannot be red against today's code): stored Outputs
// keep rendering unchanged when their `chartOptions` hold keys the server now rejects on write. The renderer must
// never throw on, or react to, an unknown entry or option. Failable by mutation (a renderer that throws on an unknown
// chartOptions key turns every case red): recorded in the change's evidence-mutations.txt.

const themeTokens: ChartThemeTokens = {
  surfaceStrong: "#1a1d24",
  borderSubtle: "#d0d5dd",
  text: "#abcdef",
  fontSans: "Inter, sans-serif",
  fontMono: "ui-monospace, monospace",
  shadowSoft: "0 1px 2px rgba(0,0,0,0.1)",
  radiusMd: "8px",
  accentEmphasis: "#ea580c",
  accent: "#ea580c",
  textMuted: "#778899",
  success: "#4cc38a",
  warning: "#f5b944",
  error: "#f17b67",
};

const aggregate: GroupedAggregate = {
  categories: ["east", "west"],
  values: [10, 7],
  seriesName: "sum(amount)",
  groupBy: "team",
  hasNullGroup: false,
};

function build(chartType: "bar" | "line" | "pie", chartOptions: unknown) {
  const appearance: PanelAppearance = {
    background: "transparent",
    color: "inherit",
    transparency: 0,
    chart: { ...defaultChartAppearance, chartType },
  };
  return buildChartOption({
    appearance,
    chartAggregate: aggregate,
    chartOptions: chartOptions as ChartTypeOptionsMap,
    effectiveCompact: false,
    measuredPieLegendOverlap: false,
    themeTokens,
    theme: "dark",
  });
}

describe("buildChartOption with unknown chartOptions keys (stored legacy Outputs)", () => {
  const known: Record<string, ChartTypeOptionsMap> = {
    bar: { bar: { stacking: "stacked" } },
    line: { line: { smooth: true } },
    pie: { pie: { donutHolePct: 40 } },
  };
  const withUnknown = (base: ChartTypeOptionsMap) => ({
    ...base,
    bar: { ...base.bar, stacked: true },
    area: { fill: true },
    "weird key": 1,
  });

  it.each(["bar", "line", "pie"] as const)(
    "%s renders identically with extra unknown entries and options",
    (type) => {
      expect(build(type, withUnknown(known[type]))).toEqual(build(type, known[type]));
    },
  );
});
