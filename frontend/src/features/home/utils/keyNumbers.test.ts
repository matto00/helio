import { makeOutputPanel } from "../../../test/panelFixtures";
import { makeHistory, metricPoint } from "../../panels/history/historyFixtures";
import type { Dashboard } from "../../dashboards/types/dashboard";
import type { ShelfDashboardContent } from "../hooks/useShelfContent";
import { formatChange } from "./formatKeyNumber";
import { collectKeyNumbers } from "./keyNumbers";

// The ticket's gap "key numbers read 'No change' on thin dev history": a multi-point history with distinct values must
// read a real delta, and only a genuinely flat or single-point history reads "No change" / "First reading".

const dashboard = {
  id: "d1",
  name: "Sales",
  layout: { lg: [{ panelId: "p1", x: 0, y: 0, w: 4, h: 3 }], md: [], sm: [], xs: [] },
} as unknown as Dashboard;

function contentWith(
  history: ReturnType<typeof makeHistory>,
): Record<string, ShelfDashboardContent> {
  return {
    d1: {
      panels: [
        makeOutputPanel({
          id: "p1",
          dashboardId: "d1",
          title: "Revenue",
          config: { outputId: "o1" },
        }),
      ],
      outputs: {
        o1: { outputId: "o1", name: "Revenue", kind: "metric", unit: null, schema: [], history },
      },
    },
  };
}

const first = (content: Record<string, ShelfDashboardContent>) =>
  collectKeyNumbers([dashboard], content)[0];

describe("key numbers over a seeded multi-point history", () => {
  it("with no compare window, derives the change from the previous recorded run", () => {
    const history = makeHistory({
      compare: null,
      baseline: null,
      delta: null,
      pct: null,
      points: [
        metricPoint("2026-10-05T10:00:00Z", 1100),
        metricPoint("2026-10-04T10:00:00Z", 1000),
        metricPoint("2026-10-03T10:00:00Z", 900),
      ],
      current: { capturedAt: "2026-10-05T10:00:00Z", rowCount: 10, value: 1100 },
    });
    const item = first(contentWith(history));
    expect(item.change).toMatchObject({ value: 1100, delta: 100, window: "previous_run" });
    expect(item.change.pct).toBeCloseTo(10);
    expect(formatChange(item.change.pct, item.change.delta)).toBe("▲ 10%");
  });

  it("with a server compare window, uses the server's delta and pct", () => {
    const item = first(contentWith(makeHistory()));
    expect(item.change).toMatchObject({ value: 1204, delta: 129, fromServer: true });
    expect(formatChange(item.change.pct, item.change.delta)).toBe("▲ 12%");
  });

  it("reads a drop as a down change, not 'No change'", () => {
    const history = makeHistory({
      compare: null,
      delta: null,
      pct: null,
      current: { capturedAt: "2026-10-05T10:00:00Z", rowCount: 10, value: 900 },
      points: [metricPoint("2026-10-05T10:00:00Z", 900), metricPoint("2026-10-04T10:00:00Z", 1000)],
    });
    const item = first(contentWith(history));
    expect(formatChange(item.change.pct, item.change.delta)).toBe("▼ 10%");
  });

  it("reads 'No change' only when the value really did not move", () => {
    const history = makeHistory({
      compare: null,
      delta: null,
      pct: null,
      points: [
        metricPoint("2026-10-05T10:00:00Z", 1204),
        metricPoint("2026-10-04T10:00:00Z", 1204),
      ],
    });
    const item = first(contentWith(history));
    expect(formatChange(item.change.pct, item.change.delta)).toBe("No change");
  });

  it("a single-point history has no change at all (rendered as 'First reading')", () => {
    const history = makeHistory({
      compare: null,
      delta: null,
      pct: null,
      points: [metricPoint("2026-10-05T10:00:00Z", 1204)],
    });
    const item = first(contentWith(history));
    expect(formatChange(item.change.pct, item.change.delta)).toBeNull();
  });
});
