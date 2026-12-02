/**
 * HEL-597 — `rateLimit` on a REST source, MCP half. Covers (1) the zod schema and (2) the three forwarding sites (the
 * `create_rest_data_source` handler, `HelioApi.createRestDataSource` and an inline `rest_api` pipeline root) asserted
 * against a real `node:http` server, so the outgoing `POST /api/sources` body is what is checked: the zod schema accepts
 * `rateLimit` whether or not a forward exists, so only the body the server receives proves it was sent.
 */

import * as http from "node:http";
import type { AddressInfo } from "node:net";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import { createRestDataSourceSchema } from "./restDataSourceSchema.js";
import { addPipelineRootHandler } from "./pipelinesHandlers.js";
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
const rateLimit = { maxRetries: 2, maxWaitSeconds: 30, retryOn503: true, minIntervalMs: 250 };
const sentRateLimit = (body: unknown): unknown =>
  (body as { config: { rateLimit?: unknown } }).config.rateLimit;

describe("createRestDataSourceSchema rateLimit", () => {
  const valid: unknown[] = [
    {},
    { maxRetries: 0 },
    { maxRetries: 10, maxWaitSeconds: 120, retryOn503: false, minIntervalMs: 60000 },
    { maxWaitSeconds: 1, minIntervalMs: 0 },
  ];
  it.each(valid)("accepts %j", (value) => {
    expect(createRestDataSourceSchema.safeParse({ ...base, rateLimit: value }).success).toBe(true);
  });

  const invalid: unknown[] = [
    { maxRetries: -1 },
    { maxRetries: 11 },
    { maxRetries: 1.5 },
    { maxWaitSeconds: 0 },
    { maxWaitSeconds: 121 },
    { minIntervalMs: 60001 },
    { retryOn503: "yes" },
    { retries: 5 },
    "fast",
  ];
  it.each(invalid)("rejects %j", (value) => {
    expect(createRestDataSourceSchema.safeParse({ ...base, rateLimit: value }).success).toBe(false);
  });
});

describe("HEL-597 rateLimit forwarding — real HTTP server", () => {
  let harness: Awaited<ReturnType<typeof startHarness>>;
  afterEach(async () => {
    await harness?.close();
  });

  it("the create_rest_data_source tool handler sends rateLimit in the POST /api/sources body", async () => {
    harness = await startHarness();
    const handlers: Record<string, (args: unknown) => Promise<unknown>> = {};
    registerWriteTools(
      {
        registerTool: (
          name: string,
          _def: unknown,
          handler: (args: unknown) => Promise<unknown>,
        ) => {
          handlers[name] = handler;
        },
      } as never,
      harness.api,
    );
    await handlers["create_rest_data_source"]!(
      createRestDataSourceSchema.parse({ ...base, rateLimit }),
    );
    expect(harness.bodies).toHaveLength(1);
    expect(sentRateLimit(harness.bodies[0])).toEqual(rateLimit);
  });

  it("HelioApi.createRestDataSource sends rateLimit", async () => {
    harness = await startHarness();
    await harness.api.createRestDataSource({ name: "n", connectorId: "c", rateLimit });
    expect(sentRateLimit(harness.bodies[0])).toEqual(rateLimit);
  });

  it("an inline rest_api pipeline root sends rateLimit", async () => {
    harness = await startHarness();
    await addPipelineRootHandler(harness.api, {
      pipelineId: "pipeline-1",
      source: { type: "rest_api", name: "Inline", config: { connectorId: "conn-1", rateLimit } },
    });
    expect(sentRateLimit(harness.bodies[0])).toEqual(rateLimit);
  });

  it("sends no rateLimit key at all when none is given", async () => {
    harness = await startHarness();
    await harness.api.createRestDataSource({ name: "n", connectorId: "c" });
    expect((harness.bodies[0] as { config: Record<string, unknown> }).config).not.toHaveProperty(
      "rateLimit",
    );
  });
});
