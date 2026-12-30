/**
 * HEL-1907 — `update_data_source` edits a REST/SQL source's config in place. Covers (1) the bounds and the create-only refusals,
 * done BEFORE any request (a real `node:http` server counts what arrives), (2) the PATCH body shape, equal to the request fixtures
 * the backend's `SourceConfigEditRoutesSpec` accepted, and (3) the response fixtures read through this package's types.
 */

import * as fs from "node:fs";
import * as http from "node:http";
import type { AddressInfo } from "node:net";
import * as path from "node:path";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import { registerWriteEditTools } from "./writeEdits.js";
import {
  buildUpdateDataSourceBody,
  UPDATE_DATA_SOURCE_DESCRIPTION,
  updateDataSourceConfigSchema,
} from "./updateDataSource.js";

const FIXTURES = path.resolve(__dirname, "../../../shared-test-fixtures/source-config-edit");
const fixture = (name: string): Record<string, unknown> =>
  JSON.parse(fs.readFileSync(path.join(FIXTURES, name), "utf8")) as Record<string, unknown>;

async function startHarness(respondWith: unknown) {
  const bodies: unknown[] = [];
  const server = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => {
      const raw = Buffer.concat(chunks).toString("utf8");
      bodies.push({ method: req.method, url: req.url, body: raw ? JSON.parse(raw) : undefined });
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify(respondWith));
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  const config: HelioConfig = { baseUrl: `http://127.0.0.1:${port}`, pat: "helio_pat_test" };
  return {
    api: new HelioApi(new HelioHttpClient(config)),
    bodies,
    close: () => new Promise<void>((r, j) => server.close((e) => (e ? j(e) : r()))),
  };
}

type Handler = (args: unknown) => Promise<{ isError?: boolean; content: Array<{ text: string }> }>;

function handler(api: HelioApi): Handler {
  const handlers: Record<string, Handler> = {};
  registerWriteEditTools(
    { registerTool: (name: string, _d: unknown, h: Handler) => (handlers[name] = h) } as never,
    api,
  );
  return handlers["update_data_source"]!;
}

describe("updateDataSourceConfigSchema bounds", () => {
  it.each([
    { rowCap: 1 },
    { rowCap: 25000 },
    { rowCap: null },
    { maxResponseBytes: 16777216 },
    { pagination: { style: "link" } },
    { pagination: null },
    { rateLimit: { maxRetries: 0 } },
    { rateLimit: null },
    { endpoint: "/v2", method: "POST", body: "{}", headers: { A: "b" }, parameters: { a: "b" } },
    { queryParams: [{ name: "a", value: "1" }] },
    { query: "SELECT 1" },
    { objectKey: "example/b.csv", rowCap: 5000 },
    { objectKey: "example/", objectMatch: "prefix", refreshMode: "newest", format: "csv" },
    { objectMatch: null, refreshMode: null, format: null },
    { rootSelector: null, body: null, bodyContentType: null, headers: null, queryParams: null },
  ])("accepts %j", (config) => {
    expect(updateDataSourceConfigSchema.safeParse(config).success).toBe(true);
  });

  it.each([
    { rowCap: 0 },
    { rowCap: 25001 },
    { rowCap: 1.5 },
    { rowCap: "5" },
    { maxResponseBytes: 0 },
    { maxResponseBytes: 16777217 },
    { pagination: { style: "bogus" } },
    { pagination: { style: "link", extra: 1 } },
    { rateLimit: { maxRetries: 11 } },
    { headers: 5 },
    { endpoint: null },
    { method: null },
    { connectorId: "c" },
    { url: "http://x" },
    { auth: {} },
    { host: "h" },
    { port: 1 },
    { password: "p" },
    { dialect: "postgresql" },
    {},
  ])("rejects %j", (config) => {
    expect(updateDataSourceConfigSchema.safeParse(config).success).toBe(false);
  });
});

describe("update_data_source description", () => {
  it("says what an edit of a billed source reads and how to get new columns", () => {
    expect(UPDATE_DATA_SOURCE_DESCRIPTION.length).toBeLessThanOrEqual(4096);
    expect(UPDATE_DATA_SOURCE_DESCRIPTION).toContain("runs no billed query");
    expect(UPDATE_DATA_SOURCE_DESCRIPTION).toContain("keeps its old columns");
    expect(UPDATE_DATA_SOURCE_DESCRIPTION).toContain(
      'with "Re-read columns" in the source\'s settings',
    );
  });
});

describe("buildUpdateDataSourceBody", () => {
  it("includes only what was supplied", () => {
    expect(buildUpdateDataSourceBody({ name: "n" })).toEqual({ name: "n" });
    expect(buildUpdateDataSourceBody({ config: { rowCap: 5 } })).toEqual({ config: { rowCap: 5 } });
    expect(buildUpdateDataSourceBody({ name: "n", config: { rowCap: 5 } })).toEqual({
      name: "n",
      config: { rowCap: 5 },
    });
  });

  it("refuses neither name nor config, an empty config and a blank name", () => {
    expect(() => buildUpdateDataSourceBody({})).toThrow(/name or config/i);
    expect(() => buildUpdateDataSourceBody({ config: {} })).toThrow(/at least one/i);
    expect(() => buildUpdateDataSourceBody({ name: "  " })).toThrow(/name/i);
  });
});

describe("update_data_source — real HTTP server", () => {
  let harness: Awaited<ReturnType<typeof startHarness>>;
  afterEach(async () => {
    await harness?.close();
  });

  it("renames with a name-only body and returns the data source", async () => {
    harness = await startHarness({ id: "src-1", name: "renamed", type: "rest_api" });
    const result = await handler(harness.api)({ dataSourceId: "src-1", name: "renamed" });
    expect(harness.bodies).toEqual([
      { method: "PATCH", url: "/api/data-sources/src-1", body: { name: "renamed" } },
    ]);
    expect(JSON.parse(result.content[0]!.text)).toMatchObject({ id: "src-1", name: "renamed" });
  });

  it.each(["add-pagination", "reset-row-cap", "change-endpoint", "fetch-error"])(
    "sends the %s request fixture and returns the create-shaped result of its response fixture",
    async (name) => {
      const request = fixture(`request-${name}.json`);
      const response = fixture(`response-${name}.json`) as {
        source: { id: string };
        inferredSchema?: unknown;
        fetchError?: string;
      };
      harness = await startHarness(response);
      const result = await handler(harness.api)({ dataSourceId: "src-1", ...request });
      expect(harness.bodies).toEqual([
        { method: "PATCH", url: "/api/data-sources/src-1", body: request },
      ]);
      const out = JSON.parse(result.content[0]!.text) as Record<string, unknown>;
      expect(out.source).toEqual(response.source);
      expect(out.fetchError).toBe(response.fetchError ?? null);
      expect(out.inferredSchema ?? null).toEqual(response.inferredSchema ?? null);
    },
  );

  // GUARD (HEL-2240): the list is only in `inferredSchema.fields` on the wire, and that is what the agent reads.
  it("still lists the columns in the result of a re-inferring edit (guard)", async () => {
    const response = fixture("response-change-endpoint.json");
    expect((response.source as { inferredSchema: unknown[] }).inferredSchema).toEqual([]);
    harness = await startHarness(response);
    const result = await handler(harness.api)({
      dataSourceId: "src-1",
      ...fixture("request-change-endpoint.json"),
    });
    const out = JSON.parse(result.content[0]!.text) as {
      inferredSchema: { fields: Array<{ name: string }> };
    };
    expect(out.inferredSchema.fields.map((f) => f.name)).toEqual(["id", "name"]);
  });

  it("sends a BigQuery or Snowflake edit's keys as given", async () => {
    harness = await startHarness({ source: { id: "src-1" } });
    for (const config of [
      { query: "SELECT 1", schema: "PUBLIC" },
      { database: null, schema: null, rowCap: 50 },
      { table: "events" },
    ]) {
      await handler(harness.api)({ dataSourceId: "src-1", config });
      expect(harness.bodies.at(-1)).toEqual({
        method: "PATCH",
        url: "/api/data-sources/src-1",
        body: { config },
      });
    }
  });

  it("refuses a warehouse source's fixed settings before any request, naming the field", async () => {
    harness = await startHarness({});
    for (const field of [
      "warehouse",
      "projectId",
      "location",
      "dataset",
      "account",
      "role",
      "serviceAccountKey",
      "privateKey",
    ]) {
      const result = await handler(harness.api)({
        dataSourceId: "src-1",
        config: { [field]: "other" },
      });
      expect(result.isError).toBe(true);
      expect(result.content[0]!.text).toContain(field);
    }
    expect(harness.bodies).toEqual([]);
  });

  it("refuses out-of-bounds and create-only config before any request, naming the field", async () => {
    harness = await startHarness({});
    for (const [config, field] of [
      [{ rowCap: 0 }, "rowCap"],
      [{ maxResponseBytes: 16777217 }, "maxResponseBytes"],
      [{ connectorId: "c" }, "connectorId"],
      [{ password: "p" }, "password"],
      [{ bucket: "other" }, "bucket"],
      [{ region: "eu-west-1" }, "region"],
      [{ objectKey: null }, "objectKey"],
    ] as const) {
      const result = await handler(harness.api)({ dataSourceId: "src-1", config });
      expect(result.isError).toBe(true);
      expect(result.content[0]!.text).toContain(field);
    }
    const none = await handler(harness.api)({ dataSourceId: "src-1" });
    expect(none.isError).toBe(true);
    expect(harness.bodies).toEqual([]);
  });
});
