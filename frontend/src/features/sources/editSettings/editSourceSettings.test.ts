// HEL-1907 D8: the edit form's pure core. The patch holds exactly the keys whose controls were touched, each serialised by
// its own control; nothing is rebuilt from the whole form (that is what `buildRestSourceConfig` does and why it is not used).

import fs from "node:fs";
import path from "node:path";

import type { GcsSource, RestSource, SqlSource } from "../types/dataSource";
import { parseRestPagination } from "../pagination/restPagination";
import {
  buildConfigPatch,
  initEditState,
  isShapingPatch,
  type EditKey,
  type EditFormState,
} from "./editSourceSettings";

const restSource = {
  id: "src-1",
  name: "Orders API",
  type: "rest_api",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: {
    connectorId: "conn-1",
    endpoint: "/rows",
    method: "GET",
    queryParams: [
      { name: "a", value: "1" },
      { name: "a", value: "2" },
    ],
    headers: { "X-A": "1" },
    rootSelector: "data",
    parameters: { unused: "x" },
    pagination: { style: "link" },
    rateLimit: { maxRetries: 2 },
    rowCap: 2000,
    maxResponseBytes: 1048576,
  },
} as unknown as RestSource;

const sqlSource = {
  id: "src-2",
  name: "Warehouse",
  type: "sql",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  inferredSchema: [],
  config: {
    dialect: "postgresql",
    host: "db",
    port: 5432,
    database: "d",
    user: "u",
    password: "***",
    query: "SELECT 1",
    rowCap: 2500,
  },
} as unknown as SqlSource;

const FIXTURES = path.resolve(__dirname, "../../../../../shared-test-fixtures/source-config-edit");
const fixtureRequest = (name: string) =>
  (
    JSON.parse(fs.readFileSync(path.join(FIXTURES, `request-${name}.json`), "utf8")) as {
      config: unknown;
    }
  ).config;

function build(
  source: RestSource | SqlSource,
  touched: EditKey[],
  change: Partial<EditFormState> = {},
) {
  const state = { ...initEditState(source), ...change };
  return buildConfigPatch(source, state, new Set(touched));
}

describe("initEditState", () => {
  it("prefills every REST control from the stored config, including the limits", () => {
    const s = initEditState(restSource);
    expect(s).toMatchObject({
      endpoint: "/rows",
      method: "GET",
      rootSelector: "data",
      rowCap: "2000",
      maxResponseBytes: "1048576",
      rateLimit: { maxRetries: "2", maxWaitSeconds: "", retryOn503: "", minIntervalMs: "" },
      parameters: { unused: "x" },
      headers: [{ key: "X-A", value: "1" }],
      queryParams: [
        { key: "a", value: "1" },
        { key: "a", value: "2" },
      ],
    });
    expect(s.pagination).toEqual(parseRestPagination({ style: "link" }));
  });

  it("prefills a SQL source's query and row cap", () => {
    expect(initEditState(sqlSource)).toMatchObject({ query: "SELECT 1", rowCap: "2500" });
  });
});

describe("buildConfigPatch (REST)", () => {
  it("sends nothing for an untouched form", () => {
    expect(build(restSource, []).patch).toEqual({});
  });

  it("sends only the endpoint when only the endpoint was touched, whatever else is stored", () => {
    expect(build(restSource, ["endpoint"], { endpoint: " /v2 " }).patch).toEqual({
      endpoint: "/v2",
    });
  });

  it("sends a cleared optional control as null", () => {
    const patch = build(restSource, ["rowCap", "maxResponseBytes", "headers", "rootSelector"], {
      rowCap: "",
      maxResponseBytes: "  ",
      headers: [],
      rootSelector: "",
    }).patch;
    expect(patch).toEqual({
      rowCap: null,
      maxResponseBytes: null,
      headers: null,
      rootSelector: null,
    });
  });

  it("sends null for a cleared pagination style and for an all-empty rate limit", () => {
    const patch = build(restSource, ["pagination", "rateLimit"], {
      pagination: { style: "", values: {} },
      rateLimit: { maxRetries: "", maxWaitSeconds: "", retryOn503: "", minIntervalMs: "" },
    }).patch;
    expect(patch).toEqual({ pagination: null, rateLimit: null });
  });

  it("serialises a touched rate limit with only the filled sub-fields, typed", () => {
    const patch = build(restSource, ["rateLimit"], {
      rateLimit: { maxRetries: "3", maxWaitSeconds: "", retryOn503: "true", minIntervalMs: "100" },
    }).patch;
    expect(patch).toEqual({ rateLimit: { maxRetries: 3, retryOn503: true, minIntervalMs: 100 } });
  });

  it("sends a touched pagination built from its control, and sends an untouched one never", () => {
    const state = parseRestPagination({ style: "offset", limit: 50, maxRequests: 4 });
    expect(build(restSource, ["pagination"], { pagination: state }).patch).toEqual({
      pagination: { style: "offset", limit: 50, maxRequests: 4 },
    });
    expect(build(restSource, ["rowCap"]).patch).not.toHaveProperty("pagination");
  });

  it("keeps duplicate query params, in order, when they were touched", () => {
    const patch = build(restSource, ["queryParams"], {
      queryParams: [
        { key: "a", value: "1" },
        { key: "b", value: "2" },
        { key: "a", value: "3" },
      ],
    }).patch;
    expect(patch).toEqual({
      queryParams: [
        { name: "a", value: "1" },
        { name: "b", value: "2" },
        { name: "a", value: "3" },
      ],
    });
  });

  it("sends the whole parameters map, stored but unreferenced entries included, when touched", () => {
    const patch = build(restSource, ["parameters"], {
      parameters: { unused: "x", token: "t" },
    }).patch;
    expect(patch).toEqual({ parameters: { unused: "x", token: "t" } });
  });

  it("reports an invalid integer and leaves the key out", () => {
    const { patch, errors } = build(restSource, ["rowCap"], { rowCap: "12x" });
    expect(patch).not.toHaveProperty("rowCap");
    expect(errors.rowCap).toMatch(/whole number/i);
  });

  it("reports an invalid pagination field", () => {
    const { errors } = build(restSource, ["pagination"], {
      pagination: { style: "cursor", values: {} },
    });
    expect(Object.keys(errors).length).toBeGreaterThan(0);
  });
});

describe("buildConfigPatch (SQL)", () => {
  it("sends only the touched query", () => {
    expect(build(sqlSource, ["query"], { query: "SELECT 2" }).patch).toEqual({ query: "SELECT 2" });
  });

  it("sends a cleared row cap as null and refuses an empty query", () => {
    expect(build(sqlSource, ["rowCap"], { rowCap: "" }).patch).toEqual({ rowCap: null });
    expect(build(sqlSource, ["query"], { query: " " }).errors.query).toBeDefined();
  });
});

describe("isShapingPatch", () => {
  it.each([
    "endpoint",
    "method",
    "queryParams",
    "headers",
    "body",
    "bodyContentType",
    "rootSelector",
    "parameters",
    "query",
  ])("treats %s as data-shaping", (key) => expect(isShapingPatch({ [key]: null })).toBe(true));

  it.each(["pagination", "rateLimit", "rowCap", "maxResponseBytes"])("treats %s as tuning", (key) =>
    expect(isShapingPatch({ [key]: null })).toBe(false),
  );
});

describe.each(["gcs", "s3"] as const)("buildConfigPatch (%s)", (type) => {
  const stored = (config: Record<string, unknown>) =>
    ({
      id: "src-3",
      type,
      config: { bucket: "my-bucket", objectKey: "data.csv", ...config },
    }) as unknown as GcsSource;
  const oneFile = stored({ rowCap: 100 });
  const newest = stored({ objectKey: "exports/", objectMatch: "prefix", refreshMode: "newest" });

  function patchOf(source: GcsSource, changes: Array<[EditKey, string]>) {
    const state = { ...initEditState(source) };
    for (const [key, value] of changes) Object.assign(state, { [key]: value });
    return buildConfigPatch(source, state, new Set(changes.map(([key]) => key)));
  }

  it("prefills the object controls from the stored config", () => {
    expect(initEditState(newest)).toMatchObject({
      objectKey: "exports/",
      filesToRead: "prefix",
      readWhich: "newest",
      format: "",
      rowCap: "",
    });
    expect(initEditState(oneFile)).toMatchObject({ filesToRead: "", readWhich: "", rowCap: "100" });
  });

  it("sends only the touched keys, and a cleared cap or format as null", () => {
    expect(patchOf(oneFile, [["rowCap", "200"]]).patch).toEqual({ rowCap: 200 });
    expect(
      patchOf(oneFile, [
        ["rowCap", ""],
        ["format", ""],
        ["objectKey", " b.csv "],
      ]).patch,
    ).toEqual({ rowCap: null, format: null, objectKey: "b.csv" });
  });

  it("clears the stored mode with the match when one file is chosen", () => {
    expect(
      patchOf(newest, [
        ["filesToRead", ""],
        ["objectKey", "a.csv"],
      ]).patch,
    ).toEqual({ objectMatch: null, refreshMode: null, objectKey: "a.csv" });
    expect(patchOf(oneFile, [["filesToRead", ""]]).patch).toEqual({ objectMatch: null });
  });

  it("never sends newest once one file is chosen, however the mode was touched", () => {
    const union = stored({ objectKey: "exports/", objectMatch: "prefix" });
    for (const source of [oneFile, union, newest]) {
      const { patch } = patchOf(source, [
        ["filesToRead", "prefix"],
        ["readWhich", "newest"],
        ["filesToRead", ""],
      ]);
      expect(patch.refreshMode ?? null).toBeNull();
      expect(patch.objectMatch).toBeNull();
    }
  });

  it("sends a chosen mode, and all matching files as no mode", () => {
    expect(patchOf(newest, [["readWhich", ""]]).patch).toEqual({ refreshMode: null });
    expect(
      patchOf(oneFile, [
        ["filesToRead", "glob"],
        ["readWhich", "newest"],
      ]).patch,
    ).toEqual({ objectMatch: "glob", refreshMode: "newest" });
  });

  it("refuses an empty path and a cap that is not a whole number", () => {
    const { patch, errors } = patchOf(oneFile, [
      ["objectKey", "  "],
      ["rowCap", "1.5"],
    ]);
    expect(patch).toEqual({});
    expect(errors.objectKey).toBe("Enter the object path, e.g. exports/orders.csv.");
    expect(errors.rowCap).toMatch(/whole number/i);
  });

  it("asks for the re-read confirmation on a row cap change", () => {
    expect(isShapingPatch({ rowCap: 5 }, type)).toBe(true);
    expect(isShapingPatch({ rowCap: 5 }, "rest_api")).toBe(false);
  });
});

describe("the shared wire fixtures (server half: SourceConfigEditRoutesSpec)", () => {
  it("builds the add-pagination request the server accepted", () => {
    const patch = build(restSource, ["pagination"], {
      pagination: parseRestPagination({ style: "link" }),
    }).patch;
    expect(patch).toEqual(fixtureRequest("add-pagination"));
  });

  it("builds the reset-row-cap request the server accepted", () => {
    expect(build(restSource, ["rowCap"], { rowCap: "" }).patch).toEqual(
      fixtureRequest("reset-row-cap"),
    );
  });

  it("builds the change-endpoint request the server accepted", () => {
    expect(build(restSource, ["endpoint"], { endpoint: "/named" }).patch).toEqual(
      fixtureRequest("change-endpoint"),
    );
  });

  it("builds the fetch-error request the server accepted", () => {
    expect(build(restSource, ["endpoint"], { endpoint: "/fail" }).patch).toEqual(
      fixtureRequest("fetch-error"),
    );
  });
});
