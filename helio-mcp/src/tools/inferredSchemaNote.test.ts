/**
 * HEL-1771 -- a source's `inferredSchema` is the MATERIALIZED (runtime) column type, not the declared one
 * (`openspec/specs/schema-inference/spec.md` "Static source schema reflects materialized values"). Agents read
 * it from list_data_sources / get_workspace_context, so every tool that surfaces it, and the contract schema,
 * must say so. The text is read from the real `listTools()` result, not from the source constant.
 */

import { readFileSync } from "node:fs";
import path from "node:path";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "../server.js";
import type { HelioApi } from "../helioApi.js";

const REPO_ROOT = path.resolve(__dirname, "../../..");
const TOOLS = [
  "get_workspace_context",
  "list_data_sources",
  "create_data_source",
  "get_dataset_schema",
] as const;
const POINTER = "GET /api/data-sources/:id/schema";
// Phrases that are absent from every base description (recorded grep in the change's evidence).
const PHRASES = [
  "`inferredSchema`",
  "materialized",
  "`integer` column lists as `float`",
  "`timestamp` column lists as `string`",
];

async function listedDescriptions(): Promise<Record<string, string>> {
  const server = createServer({} as HelioApi); // never called: only lists tools
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    const { tools } = await client.listTools();
    return Object.fromEntries(tools.map((t) => [t.name, t.description ?? ""]));
  } finally {
    await client.close();
    await server.close();
  }
}

describe("inferredSchema materialized-vs-declared note (HEL-1771)", () => {
  it.each(TOOLS)("%s's listed description states the note", async (tool) => {
    const descriptions = await listedDescriptions();
    expect(Object.keys(descriptions)).toContain(tool); // non-empty guard: the tool must exist
    const text = descriptions[tool];
    for (const phrase of PHRASES) expect(text).toContain(phrase);
    expect(text).toContain(POINTER);
    expect(text).toContain("`dataset` source"); // scoped: never a universal claim (skeptic-final-1 CR1)
    expect(text).toContain("JSON, REST or SQL source");
    // get_dataset_schema is the pointer target and must not tell the agent to call itself.
    if (tool === "get_dataset_schema") expect(text).not.toContain("come from get_dataset_schema");
    else expect(text).toContain("come from get_dataset_schema");
  });

  it("data-source.schema.json's top-level description states the note", () => {
    const schema = JSON.parse(
      readFileSync(path.join(REPO_ROOT, "schemas/sources/data-source.schema.json"), "utf8"),
    ) as { description?: string };
    expect(typeof schema.description).toBe("string");
    expect(schema.description).toContain("materialized");
    expect(schema.description).toContain(POINTER);
    expect(schema.description).toContain("JSON, REST and SQL sources");
  });
});
