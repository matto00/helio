/**
 * Shared test helpers of the `server*.test.ts` files, split from `server.test.ts` (HEL-1945).
 */

import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "../server.js";
import type { HelioApi } from "../helioApi.js";

export async function listRegisteredToolNames(): Promise<string[]> {
  const fakeApi = {} as HelioApi; // never called -- this test only lists tools, never invokes one.
  const server = createServer(fakeApi);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });

  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    const { tools } = await client.listTools();
    return tools.map((t) => t.name);
  } finally {
    await client.close();
    await server.close();
  }
}

/** Full `listTools()` records, not just names — for asserting on the advertised
 *  `inputSchema` itself (skeptic-final-2.md CR1: distinct from `callTool`, which never reads
 *  the advertised schema and so cannot catch a normalization regression like this one). */
export async function listRegisteredTools(): Promise<
  Awaited<ReturnType<Client["listTools"]>>["tools"]
> {
  const fakeApi = {} as HelioApi; // never called -- this test only lists tools, never invokes one.
  const server = createServer(fakeApi);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });

  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    const { tools } = await client.listTools();
    return tools;
  } finally {
    await client.close();
    await server.close();
  }
}
