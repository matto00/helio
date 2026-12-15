import { MissingDashboardIdError, dashboardApiPath, isRealDashboardId } from "./dashboardApiPath";

// HEL-2135: the one builder of `/api/dashboards/:id/...` request paths. It refuses a missing id before any request is made.
// The original sighting of `/api/dashboards/undefined/panels` was never reproduced; this only proves such a path cannot
// be built here.

const MISSING: Array<[string, unknown]> = [
  ["undefined", undefined],
  ["null", null],
  ["an empty string", ""],
  ['the string "undefined"', "undefined"],
  ['the string "null"', "null"],
];

describe("isRealDashboardId", () => {
  it.each(MISSING)("is false for %s", (_label, value) => {
    expect(isRealDashboardId(value)).toBe(false);
  });

  it.each([
    ["a uuid", "0d2ee567-cbf7-41e0-9662-bedff18c717d"],
    ["a short id", "d1"],
  ])("is true for %s", (_label, value) => {
    expect(isRealDashboardId(value)).toBe(true);
  });

  it("is false for a non-string", () => {
    expect(isRealDashboardId(42)).toBe(false);
  });
});

describe("dashboardApiPath", () => {
  it.each(MISSING)("throws MissingDashboardIdError for %s", (_label, value) => {
    expect(() => dashboardApiPath(value as string, "panels")).toThrow(MissingDashboardIdError);
    expect(() => dashboardApiPath(value as string, "panels")).toThrow(/missing dashboard id/i);
  });

  it("builds the same paths the raw literals built", () => {
    expect(dashboardApiPath("d1")).toBe("/api/dashboards/d1");
    expect(dashboardApiPath("d1", "panels")).toBe("/api/dashboards/d1/panels");
    expect(dashboardApiPath("d1", "panels", "p1", "rows")).toBe(
      "/api/dashboards/d1/panels/p1/rows",
    );
    expect(dashboardApiPath("d1", "layout", "repair")).toBe("/api/dashboards/d1/layout/repair");
  });

  it("encodes the id and each segment", () => {
    expect(dashboardApiPath("a b/c", "panels")).toBe("/api/dashboards/a%20b%2Fc/panels");
    expect(dashboardApiPath("d1", "share-tokens", "t/1")).toBe(
      "/api/dashboards/d1/share-tokens/t%2F1",
    );
  });
});
