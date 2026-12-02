/**
 * Prints helio-mcp's registered MCP surface -- `tools/list`, `resources/list`,
 * `resources/templates/list` and `prompts/list`, in the order the server returns them -- as
 * stable JSON on stdout. Run it before and after a structure-only refactor and diff the two
 * outputs: an empty diff proves the tool surface (names, descriptions, input schemas, order)
 * is byte-identical (HEL-1945).
 *
 * Usage: `npx --prefix helio-mcp tsx helio-mcp/scripts/dumpToolSurface.ts > surface.json`
 */

import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { ErrorCode, McpError } from "@modelcontextprotocol/sdk/types.js";
import type { HelioApi } from "../src/helioApi.js";
import { createServer } from "../src/server.js";

/** A list the server does not offer (no such capability registered) answers "method not found";
 *  record that as a stable marker so the dump still diffs cleanly. */
async function listOrUnsupported(list: () => Promise<unknown>): Promise<unknown> {
  try {
    return await list();
  } catch (err) {
    if (err instanceof McpError && err.code === ErrorCode.MethodNotFound) return "unsupported";
    throw err;
  }
}

async function main(): Promise<void> {
  // Registration never calls the API, so an empty stand-in is enough to list the surface.
  const server = createServer({} as unknown as HelioApi);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "dump-tool-surface", version: "0.0.0" });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);

  const surface = {
    tools: (await client.listTools()).tools,
    resources: (await client.listResources()).resources,
    resourceTemplates: await listOrUnsupported(
      async () => (await client.listResourceTemplates()).resourceTemplates,
    ),
    prompts: await listOrUnsupported(async () => (await client.listPrompts()).prompts),
  };
  process.stdout.write(`${JSON.stringify(surface, null, 2)}\n`);
  await client.close();
  await server.close();
}

main().catch((err: unknown) => {
  console.error(err);
  process.exit(1);
});
