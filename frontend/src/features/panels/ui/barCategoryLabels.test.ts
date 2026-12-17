import { BAR_LABEL_GAP_PX, wrapCategoryLabel } from "./barCategoryLabels";
import {
  buildDefault,
  charsPerLine,
  drawnLabels,
  ENDPOINTS,
  xAxisOf,
  yAxisOf,
} from "./defaultChartRendering.testSupport";
import { stepChartWidth } from "./useChartCompact";

// HEL-1566 D3 -- a bar chart with 1 to 8 categories shows every category label: wrapped, then shortened.

const W = 496;
const LONG = [
  "Quarterly revenue forecast review",
  "Customer onboarding checklist",
  "Infrastructure migration plan",
  "Marketing campaign performance",
  "Support ticket escalation path",
  "Engineering hiring pipeline",
  "Partner integration backlog",
  "Security audit follow-ups",
];

describe("wrapCategoryLabel", () => {
  it("keeps a label that fits on one line", () => {
    expect(wrapCategoryLabel("GET /feed", 12, 2)).toBe("GET /feed");
  });
  it("wraps at a space onto a second line", () => {
    expect(wrapCategoryLabel("POST /checkout", 11, 2)).toBe("POST\n/checkout");
  });
  it("wraps after a slash, dash or underscore", () => {
    expect(wrapCategoryLabel("api/v2/orders", 8, 2)).toBe("api/v2/\norders");
    expect(wrapCategoryLabel("last-seven-days", 8, 2)).toBe("last-\nseven-d…");
  });
  it("ends in an ellipsis when a word is longer than a line or a third line is needed", () => {
    expect(wrapCategoryLabel("w".repeat(30), 10, 2)).toBe("wwwwwwwww-\nwwwwwwwww…");
    expect(wrapCategoryLabel("one two three four five six", 8, 2)).toBe("one two\nthree f…");
  });
  it("counts a full-width character as two", () => {
    expect(wrapCategoryLabel("日本語日本語", 6, 2)).toBe("日本語\n日本語");
  });
  it("a one-line label is cut with an ellipsis", () => {
    expect(wrapCategoryLabel("GET /dashboards/latest", 10, 1)).toBe("GET /dash…");
  });
});

describe("stepChartWidth", () => {
  it("rounds down to 32 px steps", () => {
    expect(stepChartWidth(496)).toBe(480);
    expect(stepChartWidth(511)).toBe(480);
    expect(stepChartWidth(512)).toBe(512);
    expect(stepChartWidth(0)).toBe(0);
    expect(stepChartWidth(Number.NaN)).toBe(0);
  });
});

describe("bar category labels (HEL-1566 D3)", () => {
  it.each([480, 512])("shows all five endpoints in full on up to two lines at %ipx", (width) => {
    const option = buildDefault(ENDPOINTS, { barLabelWidth: width });
    const axis = xAxisOf(option);
    expect(axis.axisLabel?.interval).toBe(0);
    const labels = drawnLabels(option);
    expect(labels).toHaveLength(5);
    labels.forEach((text, i) => {
      expect(text).not.toContain("…");
      expect(text.replaceAll("\n", " ")).toBe(ENDPOINTS[i]);
      expect(text.split("\n").length).toBeLessThanOrEqual(2);
    });
  });

  it("shortens eight long names with an ellipsis, none beyond two lines or the line limit", () => {
    const option = buildDefault(LONG, { barLabelWidth: 480 });
    const limit = charsPerLine(option);
    const labels = drawnLabels(option);
    expect(labels).toHaveLength(8);
    labels.forEach((text) => {
      const lines = text.split("\n");
      expect(lines.length).toBeLessThanOrEqual(2);
      lines.forEach((line) => expect(line.length).toBeLessThanOrEqual(limit));
    });
    expect(labels.some((t) => t.includes("…"))).toBe(true);
    // The axis data is untouched, so the tooltip, clicks and cross-filter keep the full name.
    expect(xAxisOf(option).data).toEqual(LONG);
  });

  it("retries at the compact font when the 12px label would be shortened and 10px is not", () => {
    const names = [
      "Revenue growth",
      "Pipeline stages",
      "Customer orders",
      "Network traffic",
      "Monthly signups",
      "Weekly renewals",
      "Support tickets",
      "Product returns",
    ];
    const option = buildDefault(names, { barLabelWidth: 480 });
    expect(xAxisOf(option).axisLabel?.fontSize).toBe(10);
    expect(drawnLabels(option).every((t) => !t.includes("…"))).toBe(true);
  });

  it("a word longer than a 12px line is broken mid-word, so the 10px retry is tried and wins when the word fits", () => {
    const words = [
      "Revenue",
      "Network",
      "Monthly",
      "Support",
      "Product",
      "Pending",
      "Billing",
      "Success",
    ];
    const option = buildDefault(words, { barLabelWidth: 480 });
    expect(xAxisOf(option).axisLabel?.fontSize).toBe(10);
    expect(drawnLabels(option)).toEqual(words);
  });

  it("accepts a split word only when the 10px line splits the word too, and then with a hyphen", () => {
    const words = Array.from({ length: 8 }, (_, i) => `Infrastructure${i}`.slice(0, 14));
    const option = buildDefault(words, { barLabelWidth: 480 });
    expect(xAxisOf(option).axisLabel?.fontSize).toBe(10);
    const labels = drawnLabels(option);
    expect(labels.some((t) => t.includes("\n"))).toBe(true);
    expect(labels.every((t) => !t.includes("…"))).toBe(true);
    // Every break is marked with a hyphen, and the tail is at least 3 characters.
    expect(labels.every((t) => /^[A-Za-z]+-\n[A-Za-z]{3,}$/.test(t))).toBe(true);
    expect(labels.map((t) => t.replace("-\n", ""))).toEqual(words);
  });

  it("keeps the 12px font when every label fits at it", () => {
    expect(xAxisOf(buildDefault(ENDPOINTS, { barLabelWidth: 480 })).axisLabel?.fontSize).not.toBe(
      10,
    );
  });

  it("ties the fit gap to textMargin so hideOverlap never hides what the fit allows", () => {
    const margin = xAxisOf(buildDefault(ENDPOINTS, { barLabelWidth: 480 })).axisLabel?.textMargin;
    expect(margin).toEqual([0, BAR_LABEL_GAP_PX / 2]);
    expect(xAxisOf(buildDefault(ENDPOINTS, { barLabelWidth: 480 })).axisLabel?.hideOverlap).toBe(
      true,
    );
  });

  it("leaves nine or more categories as they were", () => {
    const nine = Array.from({ length: 9 }, (_, i) => `Category number ${i}`);
    expect(buildDefault(nine, { barLabelWidth: 480 })).toEqual(buildDefault(nine));
  });

  it("builds exactly main's option when the width is unknown or the chart is not a bar", () => {
    expect(buildDefault(ENDPOINTS, { barLabelWidth: 0 })).toEqual(buildDefault(ENDPOINTS));
    const line = buildDefault(ENDPOINTS, { chartType: "line", barLabelWidth: 480 });
    expect(xAxisOf(line).axisLabel?.formatter).toBeUndefined();
  });

  it("reuses the formatter on an identical rebuild so the option does not change", () => {
    const a = xAxisOf(buildDefault(ENDPOINTS, { barLabelWidth: 480 })).axisLabel?.formatter;
    const b = xAxisOf(buildDefault(ENDPOINTS, { barLabelWidth: 480 })).axisLabel?.formatter;
    expect(a).toBe(b);
  });

  it("gives each label a narrower slot beside a stored x-axis name", () => {
    const plain = charsPerLine(buildDefault(LONG, { barLabelWidth: 480 }));
    const named = charsPerLine(
      buildDefault(LONG, {
        barLabelWidth: 480,
        chart: {
          axisLabels: { x: { show: true, label: "Endpoint" }, y: { show: true, label: "" } },
        },
      }),
    );
    expect(named).toBeLessThan(plain);
  });

  it("reserves a longer value label's room: a six-digit value gives shorter lines than a one-digit one", () => {
    const small = charsPerLine(
      buildDefault(LONG, { barLabelWidth: 480, rawRows: LONG.map((n) => [n, "1", "0"]) }),
    );
    const big = charsPerLine(
      buildDefault(LONG, { barLabelWidth: 480, rawRows: LONG.map((n) => [n, "123456789", "0"]) }),
    );
    expect(big).toBeLessThan(small);
  });

  it("reserves the room a longer reference value needs than the data", () => {
    const rows = LONG.map((n) => [n, "1", "0"]);
    const plain = charsPerLine(buildDefault(LONG, { barLabelWidth: 480, rawRows: rows }));
    const marked = charsPerLine(
      buildDefault(LONG, {
        barLabelWidth: 480,
        rawRows: rows,
        referenceMarks: { lines: [{ value: 123456789 }], bands: [] },
      }),
    );
    expect(marked).toBeLessThan(plain);
  });

  describe("value-label room beside a stack of opposite signs", () => {
    const stackRows = (inValue: number, outValue: number) =>
      LONG.flatMap((n) => [
        [n, String(inValue), "in"],
        [n, String(outValue), "out"],
      ]);
    const perLineOf = (stacking: "stacked" | "none", rawRows: string[][]) =>
      charsPerLine(
        buildDefault(LONG, {
          barLabelWidth: 480,
          rawRows,
          fieldMapping: { xAxis: "name", yAxis: "count", series: "other" },
          chartOptions: { bar: { stacking } },
        }),
      );

    it("measures the positive and the negative total, not their sum (1000000 and -1000000 are not 0)", () => {
      const rows = stackRows(1000000, -1000000);
      expect(perLineOf("stacked", rows)).toBe(perLineOf("none", rows));
    });
  });

  describe("other things that shift the plot (guards: they held before this cycle)", () => {
    const rows = LONG.map((n) => [n, "5", "a"]);
    const base = (extra: object) =>
      charsPerLine(
        buildDefault(LONG, {
          barLabelWidth: 480,
          rawRows: rows,
          fieldMapping: { xAxis: "name", yAxis: "count" },
          ...extra,
        }),
      );

    it("a 'vs' overlay series with longer values gets the room its value labels need", () => {
      const overlay = {
        label: "last year",
        points: LONG.map((n) => [n, 9876543] as [string, number]),
      };
      expect(base({ overlay })).toBeLessThan(base({}));
    });

    it("normalized stacking labels the axis 0-100%, so huge raw values take no extra room", () => {
      const huge = LONG.flatMap((n) => [
        [n, "900000000", "a"],
        [n, "100000000", "b"],
      ]);
      const small = LONG.flatMap((n) => [
        [n, "9", "a"],
        [n, "1", "b"],
      ]);
      const normalized = (rawRows: string[][]) =>
        base({
          rawRows,
          fieldMapping: { xAxis: "name", yAxis: "count", series: "other" },
          chartOptions: { bar: { stacking: "normalized" } },
        });
      expect(normalized(huge)).toBe(normalized(small));
    });
  });

  describe("a stored y-axis name", () => {
    const yName = (label: string) => ({
      axisLabels: { x: { show: true, label: "" }, y: { show: true, label } },
    });
    const perLine = (label: string, compact = false) =>
      charsPerLine(
        buildDefault(LONG, { barLabelWidth: 480, effectiveCompact: compact, chart: yName(label) }),
      );

    it("keeps half its width clear on the left when that is wider than the value labels", () => {
      expect(perLine("Response time p95 (ms)")).toBeLessThan(perLine(""));
      expect(perLine("A name of thirty-three characters!!")).toBeLessThan(
        perLine("Response time p95 (ms)"),
      );
    });

    it("changes nothing for a name whose half width fits inside the value labels", () => {
      expect(perLine("Count")).toBe(perLine(""));
    });

    it("is not reserved for in compact mode, which has room to spare", () => {
      expect(perLine("Response time p95 (ms)", true)).toBe(perLine("", true));
    });
  });

  it("resolves a stored left legend's inset (15% of the width) instead of treating it as zero", () => {
    const top = charsPerLine(buildDefault(LONG, { barLabelWidth: 480 }));
    const left = charsPerLine(
      buildDefault(LONG, {
        barLabelWidth: 480,
        chart: { legend: { show: true, position: "left" } },
      }),
    );
    expect(left).toBeLessThan(top);
  });

  it("keeps horizontal bars to one line, capped at 35% of the width", () => {
    const option = buildDefault(LONG, {
      barLabelWidth: W,
      chartOptions: { bar: { orientation: "horizontal" } },
    });
    const axis = yAxisOf(option);
    expect(axis.axisLabel?.interval).toBe(0);
    const labels = drawnLabels(option, "y");
    expect(labels).toHaveLength(8);
    labels.forEach((t) => expect(t).not.toContain("\n"));
    expect(Math.max(...labels.map((t) => t.length)) * 7.2).toBeLessThanOrEqual(0.35 * W);
    expect(labels.some((t) => t.includes("…"))).toBe(true);
  });

  it("works with date-like categories and a compact canvas", () => {
    const dates = ["2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05"];
    const option = buildDefault(dates, { barLabelWidth: 480, effectiveCompact: true });
    drawnLabels(option).forEach((t, i) => expect(t.replaceAll("\n", "")).toBe(dates[i]));
  });

  it("falls back to today's thinning when fewer than five characters fit and a label would be cut", () => {
    const narrow = buildDefault(LONG, { barLabelWidth: 128 });
    expect(xAxisOf(narrow).axisLabel?.formatter).toBeUndefined();
  });
});
