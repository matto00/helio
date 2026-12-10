import { deriveRecentChanges } from "./recentChanges";
import type { OutputHistory } from "../../panels/history/outputHistoryService";
import type { Panel } from "../../panels/types/panel";
import type { Dashboard } from "../../dashboards/types/dashboard";
import { extremeSources } from "../hooks/useRecentChanges";
import { newExtreme } from "./shelfContent";

const NOW = Date.parse("2026-12-08T12:00:00Z");
const hoursAgo = (h: number) => new Date(NOW - h * 3_600_000).toISOString();
const dash = (
  over: Partial<Parameters<typeof deriveRecentChanges>[0]["dashboards"][number]> = {},
) => ({
  id: "d1",
  name: "Ops",
  lastUpdated: hoursAgo(24 * 30),
  contentUpdatedAt: null,
  dataUpdatedAt: null,
  ...over,
});

describe("deriveRecentChanges", () => {
  it("lists data updates, edits and extremes newest first", () => {
    const changes = deriveRecentChanges({
      now: NOW,
      extremes: [{ dashboardId: "d1", name: "Revenue", extreme: "high", at: NOW - 3 * 3_600_000 }],
      dashboards: [dash({ dataUpdatedAt: hoursAgo(1), contentUpdatedAt: hoursAgo(30) })],
    });
    expect(changes.map((c) => c.text)).toEqual([
      "Ops got new data",
      "Revenue hit a new high",
      "You edited Ops",
    ]);
  });

  it("drops anything older than the window and extremes that are not extremes", () => {
    const changes = deriveRecentChanges({
      now: NOW,
      extremes: [
        { dashboardId: "d1", name: "Flat", extreme: null, at: NOW },
        { dashboardId: "d1", name: "Old", extreme: "low", at: NOW - 9 * 24 * 3_600_000 },
      ],
      dashboards: [dash()],
    });
    expect(changes).toEqual([]);
  });

  it("falls back to the dashboard's lastUpdated for the edit time, and caps the list", () => {
    const many = Array.from({ length: 9 }, (_, i) => ({
      dashboardId: "d1",
      name: `Output ${i}`,
      extreme: "high" as const,
      at: NOW - i * 3_600_000,
    }));
    const changes = deriveRecentChanges({
      now: NOW,
      extremes: many,
      dashboards: [dash({ lastUpdated: hoursAgo(2) })],
    });
    expect(changes).toHaveLength(6);
    expect(
      deriveRecentChanges({
        now: NOW,
        extremes: [],
        dashboards: [dash({ lastUpdated: hoursAgo(2) })],
      })[0].text,
    ).toBe("You edited Ops");
  });
});

describe("newExtreme", () => {
  it("needs four values and a strict record", () => {
    expect(newExtreme([1, 2])).toBeNull();
    expect(newExtreme([1, 2, 3, 4])).toBe("high");
    expect(newExtreme([5, 4, 3, 1])).toBe("low");
    expect(newExtreme([1, 5, 3, 5])).toBeNull();
  });
});

describe("extremeSources: only a time series can hit a new high or low", () => {
  const dashboard = {
    id: "d1",
    layout: { lg: [{ panelId: "p1", x: 0, y: 0, w: 12, h: 4 }], md: [], sm: [], xs: [] },
  } as unknown as Dashboard;
  const panels = [
    { id: "p1", type: "output", title: "Chart", config: { outputId: "o1" } },
  ] as unknown as Panel[];

  // Both stored as `mode: "rows"`, as the server does for a bar-per-region chart and a daily line alike.
  function content(xName: string, xType: string, points: [string, number][]) {
    const history = {
      compare: null,
      current: {
        capturedAt: "2026-12-08T10:00:00Z",
        rowCount: points.length,
        value: null,
        series: { mode: "rows", x: xName, y: "revenue", agg: null, points },
      },
      baseline: null,
      delta: null,
      pct: null,
      availableFrom: null,
      sparkline: [],
      points: [],
    } as unknown as OutputHistory;
    return {
      d1: {
        panels,
        outputs: {
          o1: {
            outputId: "o1",
            name: "Chart",
            kind: "chart",
            unit: null,
            history,
            schema: [
              { name: xName, type: xType },
              { name: "revenue", type: "float" },
            ],
          },
        },
      },
    };
  }

  it("ignores a categorical series (a bar per region), even when its last bar is the smallest", () => {
    const regions = content("region", "string", [
      ["Europe", 111],
      ["North America", 108],
      ["Asia Pacific", 106],
      ["Latin America", 90],
    ]);
    expect(extremeSources([dashboard], regions)[0].extreme).toBeNull();
  });

  it("still reads a series over a timestamp x field", () => {
    const daily = content("date", "timestamp", [
      ["2026-12-05", 1],
      ["2026-12-06", 2],
      ["2026-12-07", 3],
      ["2026-12-08", 9],
    ]);
    expect(extremeSources([dashboard], daily)[0].extreme).toBe("high");
  });
});
