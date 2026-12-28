/**
 * HEL-2181: `list_connector_types` names and passes through the additive `transport` field
 * (`http` | `sql` | `file` | `manual`). Same real-`Client`/`McpServer`-over-`InMemoryTransport` harness as read.test.ts.
 */

import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "../server.js";
import type { HelioApi } from "../helioApi.js";
import type { ConnectorMetadataResponse } from "../types.js";

const REST: ConnectorMetadataResponse = {
  kind: "rest_api",
  displayName: "REST API",
  supportsIncremental: false,
  authKind: "configurable",
  transport: "http",
  billedPerRead: false,
  requiredFields: [{ name: "connectorId", label: "Connector", secret: false }],
};

async function withClient<T>(api: HelioApi, run: (client: Client) => Promise<T>): Promise<T> {
  const server = createServer(api);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    return await run(client);
  } finally {
    await client.close();
    await server.close();
  }
}

describe("list_connector_types transport (HEL-2181)", () => {
  it("returns the backend payload verbatim, transport included", async () => {
    const api = { listConnectors: async () => [REST] } as unknown as HelioApi;
    const result = await withClient(api, (c) =>
      c.callTool({ name: "list_connector_types", arguments: {} }),
    );
    const content = result.content as Array<{ type: string; text: string }>;
    expect(JSON.parse(content[0]?.text ?? "")).toEqual([REST]);
  });

  it("names the transport field in its description", async () => {
    const api = {} as unknown as HelioApi;
    const tools = await withClient(api, (c) => c.listTools());
    const tool = tools.tools.find((t) => t.name === "list_connector_types");
    expect(tool?.description).toMatch(/transport/);
  });
});
