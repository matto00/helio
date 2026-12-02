/**
 * HEL-1940 -- the source-list `inferredSchema` wire seam, client half. `GET /api/data-sources` sends each
 * source's `inferredSchema` as a plain ARRAY of fields (`schemas/sources/data-source.schema.json`); only the
 * create/infer envelope carries `{fields, pagingNotice}`. `get_workspace_context` must report every wire field.
 *
 * The input is the backend-written `shared-test-fixtures/data-sources/source-list-inferred-schema.json` (the
 * route's paged body, written by `InferredSchemaSeamSpec`), fed UNMODIFIED as the `listDataSources` response: the
 * only transform is placeholder substitution on the text. The expectations are derived from the fixture itself,
 * with a non-empty guard so the test can never pass vacuously.
 */

import { readFileSync } from "node:fs";
import path from "node:path";
import { buildWorkspaceContext } from "./context.js";
import type { HelioApi } from "./helioApi.js";
import { HelioApiError } from "./httpClient.js";

const REPO_ROOT = path.resolve(__dirname, "../..");
const FIXTURE = "shared-test-fixtures/data-sources/source-list-inferred-schema.json";
const IDS = {
  "{{SOURCE_1}}": "src-1",
  "{{SOURCE_2}}": "src-2",
  "{{SOURCE_3}}": "src-3",
  "{{SOURCE_4}}": "src-4",
};

function fixtureText(): string {
  let text = readFileSync(path.join(REPO_ROOT, FIXTURE), "utf8");
  for (const [placeholder, value] of Object.entries(IDS))
    text = text.split(placeholder).join(value);
  return text;
}

type ListResponse = Awaited<ReturnType<HelioApi["listDataSources"]>>;

/** The fixture as the wire carries it, read with no knowledge of helio-mcp's types. */
interface WireList {
  items: Array<{
    id: string;
    name: string;
    inferredSchema: Array<{ name: string; dataType: string }>;
  }>;
}
const wire = (): WireList => JSON.parse(fixtureText()) as WireList;

function contextApi(list: ListResponse): HelioApi {
  const page = (xs: unknown[]) => ({ items: xs, total: xs.length, offset: 0, limit: 200 });
  const notFound = async (): Promise<never> => {
    throw new HelioApiError(404, "/x", "404 Not Found");
  };
  return {
    listDataSources: async () => list,
    listDashboards: async () => page([]),
    listPipelines: async () => [],
    listPipelineShapes: async () => [],
    listAllOutputs: async () => page([]),
    listOutputPanels: async () => [],
    getAgentPreferences: async () => ({ extras: {} }),
    listAgentMemory: async () => [],
    listConnectorInstances: async () => [],
    getPipelineContextDetails: notFound,
    getPipelineContextAnalyze: notFound,
  } as unknown as HelioApi;
}

/** The unmodified fixture body, exactly as the route sends it. */
const listed = (): ListResponse => JSON.parse(fixtureText()) as ListResponse;

describe("get_workspace_context reads a listed source's inferredSchema as the wire array (HEL-1940)", () => {
  it("the fixture is the route's paged body and carries non-empty array schemas", () => {
    const body = JSON.parse(fixtureText()) as Record<string, unknown>;
    expect(Object.keys(body).sort()).toEqual(["items", "limit", "offset", "total"]);
    const w = wire();
    expect(w.items.every((s) => Array.isArray(s.inferredSchema))).toBe(true);
    expect(w.items.some((s) => s.inferredSchema.length >= 2)).toBe(true);
    expect(w.items.some((s) => s.inferredSchema.length === 0)).toBe(true);
  });

  it("full mode reports every wire field, in wire order, with its dataType as `type`", async () => {
    const context = await buildWorkspaceContext(contextApi(listed()), undefined, false);
    const w = wire();
    expect(context.dataSources).toHaveLength(w.items.length);
    w.items.forEach((s, i) => {
      expect(context.dataSources[i]!.inferredSchema).toEqual(
        s.inferredSchema.map((f) => ({ name: f.name, type: f.dataType })),
      );
    });
    expect(context.dataSources.some((s) => (s.inferredSchema ?? []).length >= 2)).toBe(true);
  });

  it("concise mode reports the wire field count", async () => {
    const context = await buildWorkspaceContext(contextApi(listed()), undefined, true);
    const w = wire();
    w.items.forEach((s, i) => {
      expect(context.dataSources[i]!.inferredSchemaFieldCount).toBe(s.inferredSchema.length);
      expect(context.dataSources[i]).not.toHaveProperty("inferredSchema");
    });
    expect(context.dataSources.some((s) => (s.inferredSchemaFieldCount ?? 0) >= 2)).toBe(true);
  });

  it("a source with no inferred fields reports [] (full) and 0 (concise)", async () => {
    const empty = wire().items.findIndex((s) => s.inferredSchema.length === 0);
    expect(empty).toBeGreaterThanOrEqual(0);
    const full = await buildWorkspaceContext(contextApi(listed()), undefined, false);
    const concise = await buildWorkspaceContext(contextApi(listed()), undefined, true);
    expect(full.dataSources[empty]!.inferredSchema).toEqual([]);
    expect(concise.dataSources[empty]!.inferredSchemaFieldCount).toBe(0);
  });
});
