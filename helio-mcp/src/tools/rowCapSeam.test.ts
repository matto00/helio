/**
 * HEL-1012 — `rowCap` / `maxResponseBytes` on a REST source and `rowCap` on a SQL source, MCP half (R7). Covers (1) the zod bounds,
 * (2) EVERY forwarding site by driving the tool handler and asserting the outgoing `POST /api/sources` body a real `node:http` server
 * receives (the zod schema accepts the fields whether or not a forward exists, so only the received body proves they were sent), and
 * (3) the run-record fixture the backend's `RowCapSeamSpec` writes, read through this package's types.
 */

import * as fs from "node:fs";
import * as http from "node:http";
import type { AddressInfo } from "node:net";
import * as path from "node:path";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import type { RunTruncationRead } from "../apiTypes/pipelines.js";
import { createRestDataSourceSchema } from "./restDataSourceSchema.js";
import { addPipelineRootHandler } from "./pipelinesHandlers.js";
import { registerWritePipelineStepTools } from "./writePipelineSteps.js";
import { registerWriteTools } from "./write.js";

async function startHarness(): Promise<{
  api: HelioApi;
  bodies: unknown[];
  close: () => Promise<void>;
}> {
  const bodies: unknown[] = [];
  const server = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on("data", (chunk: Buffer) => chunks.push(chunk));
    req.on("end", () => {
      const raw = Buffer.concat(chunks).toString("utf8");
      bodies.push(raw.length > 0 ? JSON.parse(raw) : undefined);
      res.writeHead(201, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          source: { id: "src-1", name: "n", type: "rest_api", createdAt: "", updatedAt: "" },
        }),
      );
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  const config: HelioConfig = { baseUrl: `http://127.0.0.1:${port}`, pat: "helio_pat_test" };
  return {
    api: new HelioApi(new HelioHttpClient(config)),
    bodies,
    close: () =>
      new Promise<void>((resolve, reject) =>
        server.close((err) => (err ? reject(err) : resolve())),
      ),
  };
}

const base = { name: "Widgets", connectorId: "conn-1" };
const sentConfig = (body: unknown): Record<string, unknown> =>
  (body as { config: Record<string, unknown> }).config;
const sql = {
  dialect: "postgres",
  host: "db",
  port: 5432,
  database: "d",
  user: "u",
  password: "p",
  query: "select 1",
};

function handlersOf(
  register: (server: never, api: HelioApi) => void,
  api: HelioApi,
): Record<string, (args: unknown) => Promise<unknown>> {
  const handlers: Record<string, (args: unknown) => Promise<unknown>> = {};
  register(
    {
      registerTool: (name: string, _def: unknown, handler: (args: unknown) => Promise<unknown>) => {
        handlers[name] = handler;
      },
    } as never,
    api,
  );
  return handlers;
}

describe("createRestDataSourceSchema rowCap / maxResponseBytes", () => {
  it.each([
    { rowCap: 1 },
    { rowCap: 25000 },
    { maxResponseBytes: 1 },
    { maxResponseBytes: 16777216 },
    {},
  ])("accepts %j", (extra) => {
    expect(createRestDataSourceSchema.safeParse({ ...base, ...extra }).success).toBe(true);
  });
  it.each([
    { rowCap: 0 },
    { rowCap: 25001 },
    { rowCap: 1.5 },
    { rowCap: "2000" },
    { maxResponseBytes: 0 },
    { maxResponseBytes: 16777217 },
  ])("rejects %j", (extra) => {
    expect(createRestDataSourceSchema.safeParse({ ...base, ...extra }).success).toBe(false);
  });
});

describe("HEL-1012 limit forwarding, every site — real HTTP server", () => {
  let harness: Awaited<ReturnType<typeof startHarness>>;
  afterEach(async () => {
    await harness?.close();
  });

  it("the create_rest_data_source tool handler sends rowCap and maxResponseBytes", async () => {
    harness = await startHarness();
    const handlers = handlersOf(registerWriteTools, harness.api);
    await handlers["create_rest_data_source"]!(
      createRestDataSourceSchema.parse({ ...base, rowCap: 2000, maxResponseBytes: 10485760 }),
    );
    expect(sentConfig(harness.bodies[0])).toMatchObject({
      rowCap: 2000,
      maxResponseBytes: 10485760,
    });
  });

  it("HelioApi.createRestDataSource sends both", async () => {
    harness = await startHarness();
    await harness.api.createRestDataSource({
      name: "n",
      connectorId: "c",
      rowCap: 3000,
      maxResponseBytes: 12582912,
    });
    expect(sentConfig(harness.bodies[0])).toMatchObject({
      rowCap: 3000,
      maxResponseBytes: 12582912,
    });
  });

  it("an inline rest_api pipeline root sends both", async () => {
    harness = await startHarness();
    await addPipelineRootHandler(harness.api, {
      pipelineId: "pipeline-1",
      source: {
        type: "rest_api",
        name: "Inline",
        config: { connectorId: "conn-1", rowCap: 2500, maxResponseBytes: 11534336 },
      },
    });
    expect(sentConfig(harness.bodies[0])).toMatchObject({
      rowCap: 2500,
      maxResponseBytes: 11534336,
    });
  });

  it("an inline sql pipeline root sends rowCap", async () => {
    harness = await startHarness();
    await addPipelineRootHandler(harness.api, {
      pipelineId: "pipeline-1",
      source: { type: "sql", name: "Inline", config: { ...sql, rowCap: 4000 } },
    });
    expect(sentConfig(harness.bodies[0])).toMatchObject({ rowCap: 4000 });
  });

  it("the standalone create_sql_data_source tool handler sends rowCap", async () => {
    harness = await startHarness();
    const handlers = handlersOf(registerWritePipelineStepTools, harness.api);
    await handlers["create_sql_data_source"]!({ name: "q", ...sql, rowCap: 5000 });
    expect(sentConfig(harness.bodies[0])).toMatchObject({ rowCap: 5000 });
  });

  it("HelioApi.createSqlDataSource sends rowCap", async () => {
    harness = await startHarness();
    await harness.api.createSqlDataSource({ name: "q", ...sql, rowCap: 6000 });
    expect(sentConfig(harness.bodies[0])).toMatchObject({ rowCap: 6000 });
  });

  it("sends neither key when none is given", async () => {
    harness = await startHarness();
    await harness.api.createRestDataSource({ name: "n", connectorId: "c" });
    expect(sentConfig(harness.bodies[0])).not.toHaveProperty("rowCap");
    expect(sentConfig(harness.bodies[0])).not.toHaveProperty("maxResponseBytes");
  });
});

describe("HEL-1012 run-record seam (backend RowCapSeamSpec fixture)", () => {
  const dir = path.resolve(__dirname, "../../../shared-test-fixtures/row-cap");

  it("a truncated read carries the effective cap and the notice names it", () => {
    const record = JSON.parse(
      fs.readFileSync(path.join(dir, "run-history-row-cap.json"), "utf8"),
    ) as {
      truncation: { reads: RunTruncationRead[]; notice: string };
    };
    const read: RunTruncationRead = record.truncation.reads[0]!;
    expect(read.rowCap).toBe(1200);
    expect(record.truncation.notice).toContain("1200-row run cap");
  });

  it("the source list echoes both limits on the source config", () => {
    const list = JSON.parse(
      fs.readFileSync(path.join(dir, "source-list-row-cap.json"), "utf8"),
    ) as {
      items: { config: { rowCap?: number; maxResponseBytes?: number } }[];
    };
    expect(list.items[0]!.config).toMatchObject({ rowCap: 2000, maxResponseBytes: 10485760 });
  });
});
