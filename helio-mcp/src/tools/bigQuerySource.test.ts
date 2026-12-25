/**
 * HEL-527: `create_bigquery_data_source`. The request body a real `node:http` server receives is the proof that the
 * key is forwarded, and the refusals prove the key never comes back in a tool result.
 */

import * as fs from "node:fs";
import * as http from "node:http";
import * as path from "node:path";
import type { AddressInfo } from "node:net";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import { createBigQueryDataSourceSchema, registerBigQuerySourceTools } from "./bigQuerySource.js";

const KEY = '{"type":"service_account","private_key":"-----BEGIN PRIVATE KEY-----SECRET"}';

async function harness(status = 201, body: unknown = undefined) {
  const bodies: unknown[] = [];
  const server = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on("data", (c: Buffer) => chunks.push(c));
    req.on("end", () => {
      bodies.push(JSON.parse(Buffer.concat(chunks).toString("utf8")));
      res.writeHead(status, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify(
          body ?? {
            source: {
              id: "s1",
              name: "bq",
              type: "bigquery",
              createdAt: "",
              updatedAt: "",
              config: { projectId: "p", clientEmail: "x@p", hasServiceAccountKey: true },
            },
            inferredSchema: [],
          },
        ),
      );
    });
  });
  await new Promise<void>((r) => server.listen(0, "127.0.0.1", r));
  const { port } = server.address() as AddressInfo;
  const config: HelioConfig = { baseUrl: `http://127.0.0.1:${port}`, pat: "helio_pat_test" };
  const api = new HelioApi(new HelioHttpClient(config));
  const handlers: Record<
    string,
    (a: unknown) => Promise<{ content: { text: string }[]; isError?: boolean }>
  > = {};
  registerBigQuerySourceTools(
    {
      registerTool: (n: string, _d: unknown, h: never) => {
        handlers[n] = h;
      },
    } as never,
    api,
  );
  return { bodies, handlers, close: () => new Promise<void>((r) => server.close(() => r())) };
}

describe("createBigQueryDataSourceSchema", () => {
  const base = { name: "n", projectId: "p", serviceAccountKey: KEY };
  it("accepts table mode and query mode", () => {
    expect(
      createBigQueryDataSourceSchema.safeParse({ ...base, dataset: "d", table: "t" }).success,
    ).toBe(true);
    expect(createBigQueryDataSourceSchema.safeParse({ ...base, query: "select 1" }).success).toBe(
      true,
    );
  });
  it.each([{}, { dataset: "d" }, { query: "q", dataset: "d", table: "t" }])(
    "rejects %j",
    (extra) => {
      expect(createBigQueryDataSourceSchema.safeParse({ ...base, ...extra }).success).toBe(false);
    },
  );
});

describe("create_bigquery_data_source", () => {
  it("posts type bigquery with the key in config and returns a result without the key", async () => {
    const h = await harness();
    try {
      const out = await h.handlers["create_bigquery_data_source"]!({
        name: "bq",
        projectId: "p",
        serviceAccountKey: KEY,
        query: "select 1",
      });
      expect(h.bodies[0]).toMatchObject({
        type: "bigquery",
        config: { projectId: "p", serviceAccountKey: KEY, query: "select 1" },
      });
      expect(out.isError).toBeUndefined();
      expect(out.content[0]!.text).not.toContain("PRIVATE KEY");
    } finally {
      await h.close();
    }
  });

  // GUARD (HEL-2240): the create envelope as the real routes write it carries the list only in `inferredSchema.fields`.
  it("lists the columns of the create envelope in its result (guard)", async () => {
    const envelope = JSON.parse(
      fs.readFileSync(
        path.resolve(
          __dirname,
          "../../../shared-test-fixtures/source-config-edit/response-change-endpoint.json",
        ),
        "utf8",
      ),
    ) as { source: { inferredSchema: unknown[] } };
    expect(envelope.source.inferredSchema).toEqual([]);
    const h = await harness(201, envelope);
    try {
      const out = await h.handlers["create_bigquery_data_source"]!({
        name: "bq",
        projectId: "p",
        serviceAccountKey: KEY,
        query: "select 1",
      });
      const result = JSON.parse(out.content[0]!.text) as {
        inferredSchema: { fields: Array<{ name: string }> };
      };
      expect(result.inferredSchema.fields.map((f) => f.name)).toEqual(["id", "name"]);
    } finally {
      await h.close();
    }
  });

  it("refuses an invalid combination without echoing the key and without any request", async () => {
    const h = await harness();
    try {
      const out = await h.handlers["create_bigquery_data_source"]!({
        name: "bq",
        projectId: "p",
        serviceAccountKey: KEY,
      });
      expect(out.isError).toBe(true);
      expect(out.content[0]!.text).not.toContain("PRIVATE KEY");
      expect(h.bodies).toHaveLength(0);
    } finally {
      await h.close();
    }
  });

  it("surfaces a backend 400 without the key", async () => {
    const h = await harness(400, { message: "The service account key is not valid." });
    try {
      const out = await h.handlers["create_bigquery_data_source"]!({
        name: "bq",
        projectId: "p",
        serviceAccountKey: KEY,
        query: "select 1",
      });
      expect(out.isError).toBe(true);
      expect(out.content[0]!.text).toContain("not valid");
      expect(out.content[0]!.text).not.toContain("PRIVATE KEY");
    } finally {
      await h.close();
    }
  });
});
