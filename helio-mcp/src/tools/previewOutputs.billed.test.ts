/**
 * HEL-2288: MCP decides nothing about billed sources; it forwards the backend's refusal. The server answers a preview of an Output fed by a
 * source that is billed per read with `409 SOURCE_READ_BILLED`, and the tool reports its text so the agent knows to run the pipeline. The
 * backend is a local server on the loopback interface.
 */

import * as http from "node:http";
import type { AddressInfo } from "node:net";
import { HelioApi } from "../helioApi.js";
import { HelioHttpClient } from "../httpClient.js";
import type { HelioConfig } from "../config.js";
import { registerOutputTools } from "./outputs.js";

const MESSAGE =
  "These rows come from a source that bills for every read, so a preview does not read it. Run the pipeline, then read the Output's rows.";

type Handler = (args: unknown) => Promise<{ isError?: boolean; content: Array<{ text: string }> }>;

describe("preview_outputs over a billed source (HEL-2288)", () => {
  it("relays the refusal's text after one request, with no retry", async () => {
    const requests: string[] = [];
    const server = http.createServer((req, res) => {
      requests.push(`${req.method} ${req.url}`);
      req.resume();
      req.on("end", () => {
        res.writeHead(409, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ code: "SOURCE_READ_BILLED", message: MESSAGE }));
      });
    });
    await new Promise<void>((r) => server.listen(0, "127.0.0.1", r));
    try {
      const { port } = server.address() as AddressInfo;
      const config: HelioConfig = { baseUrl: `http://127.0.0.1:${port}`, pat: "helio_pat_test" };
      const handlers: Record<string, Handler> = {};
      const registrar = {
        registerTool: (name: string, _d: unknown, h: Handler) => {
          handlers[name] = h;
        },
      } as never;
      registerOutputTools(registrar, new HelioApi(new HelioHttpClient(config)));

      const out = await handlers["preview_outputs"]!({ pipelineId: "p1" });

      expect(out.isError).toBe(true);
      expect(out.content[0]!.text).toContain(MESSAGE);
      expect(requests).toEqual(["POST /api/pipelines/p1/preview"]);
    } finally {
      await new Promise<void>((r) => server.close(() => r()));
    }
  });
});
