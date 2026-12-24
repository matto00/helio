/**
 * HEL-2252: MCP decides nothing about the `bigquerySource` flag; it forwards the backend's answer. With the flag off for the caller the backend
 * refuses a BigQuery create and config edit with `403 FEATURE_OFF`. Each tool reports that as a tool error carrying the backend's message, after
 * exactly one write request and no retry. The backend is a local server on the loopback interface. GUARDS: no tool code changes for the flag.
 */

import * as http from "node:http";
import type { AddressInfo } from "node:net";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import { registerBigQuerySourceTools } from "./bigQuerySource.js";
import { registerWriteEditTools } from "./writeEdits.js";

const KEY = '{"type":"service_account","private_key":"-----BEGIN PRIVATE KEY-----SECRET"}';
const MESSAGE = "Google BigQuery is not available for your account";

type Handler = (args: unknown) => Promise<{ isError?: boolean; content: Array<{ text: string }> }>;

async function harness() {
  const requests: string[] = [];
  const server = http.createServer((req, res) => {
    requests.push(`${req.method} ${req.url}`);
    req.resume();
    req.on("end", () => {
      res.writeHead(403, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ code: "FEATURE_OFF", message: MESSAGE }));
    });
  });
  await new Promise<void>((r) => server.listen(0, "127.0.0.1", r));
  const { port } = server.address() as AddressInfo;
  const config: HelioConfig = { baseUrl: `http://127.0.0.1:${port}`, pat: "helio_pat_test" };
  const api = new HelioApi(new HelioHttpClient(config));
  const handlers: Record<string, Handler> = {};
  const registrar = {
    registerTool: (name: string, _d: unknown, h: Handler) => {
      handlers[name] = h;
    },
  } as never;
  registerBigQuerySourceTools(registrar, api);
  registerWriteEditTools(registrar, api);
  return { requests, handlers, close: () => new Promise<void>((r) => server.close(() => r())) };
}

describe("BigQuery tools with bigquerySource off for the caller (HEL-2252)", () => {
  it("create_bigquery_data_source relays the 403 FEATURE_OFF after one write request", async () => {
    const h = await harness();
    try {
      const out = await h.handlers["create_bigquery_data_source"]!({
        name: "bq",
        projectId: "p",
        serviceAccountKey: KEY,
        query: "select 1",
      });
      expect(out.isError).toBe(true);
      expect(out.content[0]!.text).toContain(MESSAGE);
      expect(out.content[0]!.text).not.toContain("PRIVATE KEY");
      expect(h.requests).toEqual(["POST /api/sources"]);
    } finally {
      await h.close();
    }
  });

  it("update_data_source relays the 403 FEATURE_OFF of a config edit after one write request", async () => {
    const h = await harness();
    try {
      const out = await h.handlers["update_data_source"]!({
        dataSourceId: "s1",
        config: { rowCap: 5 },
      });
      expect(out.isError).toBe(true);
      expect(out.content[0]!.text).toContain(MESSAGE);
      expect(h.requests).toEqual(["PATCH /api/data-sources/s1"]);
    } finally {
      await h.close();
    }
  });
});
