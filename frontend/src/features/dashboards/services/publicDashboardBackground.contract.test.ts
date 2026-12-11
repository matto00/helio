import fs from "fs";
import path from "path";

import {
  DEFAULT_DASHBOARD_BACKGROUND,
  parseDashboardBackground,
} from "./publicDashboardBackground";

// HEL-2029 D6 seam, client half: the files the REAL public panel-list route wrote
// (`DashboardBackgroundSeamSpec`) parse through the share viewer's own parser unchanged.

const dir = path.resolve(__dirname, "../../../../../shared-test-fixtures/dashboard-background");

function fixture(name: string): unknown {
  return JSON.parse(fs.readFileSync(path.join(dir, `${name}.json`), "utf8"));
}

describe("dashboardBackground fixtures", () => {
  it.each(["flat", "gradient", "texture", "none"])("%s parses to itself", (name) => {
    const raw = fixture(name) as { color: string; gridColor: string; canvas?: unknown };
    const parsed = parseDashboardBackground(raw);
    expect(parsed).toEqual(raw);
    expect(Object.keys(parsed).sort()).toEqual(Object.keys(raw).sort());
  });

  it("falls back to the default for anything that does not parse", () => {
    expect(parseDashboardBackground(undefined)).toEqual(DEFAULT_DASHBOARD_BACKGROUND);
    expect(parseDashboardBackground(null)).toEqual(DEFAULT_DASHBOARD_BACKGROUND);
    expect(parseDashboardBackground("x")).toEqual(DEFAULT_DASHBOARD_BACKGROUND);
  });

  it("drops a canvas that does not parse but keeps the colours", () => {
    expect(
      parseDashboardBackground({
        color: "#112233",
        gridColor: "transparent",
        canvas: { kind: "texture", texture: "marble" },
      }),
    ).toEqual({ color: "#112233", gridColor: "transparent" });
    expect(
      parseDashboardBackground({
        color: "transparent",
        gridColor: "transparent",
        canvas: { kind: "gradient", stops: ["#111111"], direction: "radial" },
      }).canvas,
    ).toBeUndefined();
  });
});
