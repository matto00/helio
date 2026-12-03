/**
 * HEL-1932 -- helio-mcp relays HEL-1901's paging signals: `run_pipeline` carries `pagingStops` (read
 * from the persisted run record by runId), and `list_data_sources` / `get_workspace_context` carry a
 * source's `pagingWarning`. Every case reads the backend-written `shared-test-fixtures/paging/*.json`;
 * the only in-test transform is the documented key deletion for the pre-HEL-1901 "not recorded" state.
 */

import { readFileSync } from "node:fs";
import path from "node:path";
import { buildWorkspaceContext } from "./context.js";
import { HelioApi } from "./helioApi.js";
import { HelioApiError, type HelioHttpClient } from "./httpClient.js";
import { connectMcp, resultText, type FakeFetch } from "./testing/mcpFetchHarness.js";
import type {
  DataSourceResponse,
  PagingStop,
  PagingWarning,
  PipelineRunRecordResponse,
  PipelineSummaryResponse,
  RunResultResponse,
  RunTruncationRecord,
} from "./types.js";

const REPO_ROOT = path.resolve(__dirname, "../..");
const IDS = { "{{RUN_1}}": "run-1", "{{PIPELINE_1}}": "p1", "{{SOURCE_1}}": "src-1" };

function readJson(relative: string): unknown {
  return JSON.parse(readFileSync(path.join(REPO_ROOT, relative), "utf8"));
}

function fixture<T>(name: string): T {
  let text = readFileSync(path.join(REPO_ROOT, "shared-test-fixtures/paging", name), "utf8");
  for (const [placeholder, value] of Object.entries(IDS))
    text = text.split(placeholder).join(value);
  return JSON.parse(text) as T;
}

const clamped = () => fixture<PipelineRunRecordResponse>("run-history-clamped.json");
const pathMissing = () => fixture<PipelineRunRecordResponse>("run-history-path-missing.json");
const clean = () => fixture<PipelineRunRecordResponse>("run-history-clean.json");
const warningList = () => fixture<{ items: DataSourceResponse[] }>("source-list-warning.json");
const cleanList = () => fixture<{ items: DataSourceResponse[] }>("source-list-clean.json");

const summary: PipelineSummaryResponse = {
  id: "p1",
  name: "pipeline",
  roots: [{ id: "r1", dataSourceId: "src-1", dataSourceName: "src" }],
  lastRunStatus: "succeeded",
  lastRunAt: null,
  lastRunRowCount: null,
  ownerId: null,
  tag: null,
};

const runResult: RunResultResponse = { rows: [], rowCount: 2, runId: "run-1", sourceRowCount: 2 };

const RECORD_PATH = "/api/pipelines/p1/run-history/run-1";

/** A path-keyed fake: ONLY the exact by-id record path answers `record` (a value, or a thrown error); the
 *  pipeline summary answers its own path; every other path (notably the full `/run-history` list) throws a 404. */
function api(opts: { record: unknown | (() => never); result?: RunResultResponse }): {
  api: HelioApi;
  paths: string[];
} {
  const paths: string[] = [];
  const http = {
    post: jest.fn().mockResolvedValue(opts.result ?? runResult),
    get: jest.fn().mockImplementation(async (p: string) => {
      paths.push(p);
      if (p === RECORD_PATH) {
        if (typeof opts.record === "function") return (opts.record as () => never)();
        return opts.record;
      }
      if (p === "/api/pipelines/p1") return summary;
      throw new HelioApiError(404, p, "404 Not Found");
    }),
  } as unknown as HelioHttpClient;
  return { api: new HelioApi(http), paths };
}

const historyPaths = (paths: string[]) => paths.filter((p) => p.includes("/run-history"));

describe("run_pipeline relays pagingStops from the persisted run record (HEL-1932, HEL-1939)", () => {
  it("relays the page_size_clamped stop verbatim", async () => {
    const record = clamped();
    const outcome = await api({ record }).api.runPipeline("p1");
    expect(outcome.pagingStops).toEqual(record.truncation?.pagingStops);
    expect(outcome.pagingStops?.[0]).toMatchObject({ reason: "page_size_clamped" });
  });

  it("relays the next_path_missing stop verbatim", async () => {
    const record = pathMissing();
    const outcome = await api({ record }).api.runPipeline("p1");
    expect(outcome.pagingStops).toEqual(record.truncation?.pagingStops);
    expect(outcome.pagingStops?.[0]).toMatchObject({ reason: "next_path_missing" });
  });

  it("relays [] for a recorded run that stopped nowhere", async () => {
    const record = clean();
    expect(record.truncation?.pagingStops).toEqual([]);
    const outcome = await api({ record }).api.runPipeline("p1");
    expect(outcome.pagingStops).toEqual([]);
  });

  it("makes exactly one bounded request for the record, and none for the run history", async () => {
    const { api: a, paths } = api({ record: clamped() });
    await a.runPipeline("p1");
    expect(historyPaths(paths)).toEqual([RECORD_PATH]);
  });

  it("omits the key when the record has no pagingStops (not recorded)", async () => {
    const record = clean();
    delete (record.truncation as { pagingStops?: PagingStop[] }).pagingStops;
    const outcome = await api({ record }).api.runPipeline("p1");
    expect(outcome).not.toHaveProperty("pagingStops");
  });

  it("omits the key when the record has no truncation at all", async () => {
    const record = clean();
    delete (record as { truncation?: RunTruncationRecord }).truncation;
    const outcome = await api({ record }).api.runPipeline("p1");
    expect(outcome).not.toHaveProperty("pagingStops");
  });

  it("omits the key when the returned record is for another run id", async () => {
    const outcome = await api({ record: { ...clamped(), id: "run-9" } }).api.runPipeline("p1");
    expect(outcome).not.toHaveProperty("pagingStops");
  });

  it("omits the key, and reads no record, when the result has no runId", async () => {
    const { api: a, paths } = api({
      record: clamped(),
      result: { rows: [], rowCount: 2, sourceRowCount: 2 },
    });
    const outcome = await a.runPipeline("p1");
    expect(outcome).not.toHaveProperty("pagingStops");
    expect(historyPaths(paths)).toEqual([]);
  });

  it("omits the key when the record body is not an object", async () => {
    const outcome = await api({ record: [clamped()] }).api.runPipeline("p1");
    expect(outcome).not.toHaveProperty("pagingStops");
  });

  it("against a backend without the route (404): no key, outcome intact, and no full-history fallback", async () => {
    const { api: a, paths } = api({
      record: () => {
        throw new HelioApiError(404, RECORD_PATH, "404 Not Found");
      },
    });
    const outcome = await a.runPipeline("p1");
    expect(outcome).not.toHaveProperty("pagingStops");
    expect(outcome).toMatchObject({
      pipelineId: "p1",
      status: "succeeded",
      rowCount: 2,
      runId: "run-1",
    });
    expect(historyPaths(paths)).toEqual([RECORD_PATH]);
  });

  it.each([
    ["a 500", () => new HelioApiError(500, "/run-history", "boom")],
    ["an auth failure", () => new HelioApiError(401, "/run-history", "no")],
    ["a plain error", () => new Error("network")],
  ])(
    "omits the key and leaves the outcome intact when the record read throws %s",
    async (_n, make) => {
      const outcome = await api({
        record: () => {
          throw make();
        },
      }).api.runPipeline("p1");
      expect(outcome).not.toHaveProperty("pagingStops");
      expect(outcome).toMatchObject({
        pipelineId: "p1",
        status: "succeeded",
        rowCount: 2,
        runId: "run-1",
      });
    },
  );
});

function listFake(body: unknown): FakeFetch {
  return (url) => {
    const p = new URL(url).pathname;
    if (p === "/api/data-sources") return { status: 200, body };
    return { status: 404, body: { message: "not found" } };
  };
}

// Guard, not a red: list_data_sources relays each source unchanged (paging and lean aside), so no source mutation can fail it.
describe("list_data_sources relays pagingWarning (HEL-1932)", () => {
  it("returns the warning on the warned source and none on a clean one", async () => {
    const warned = warningList();
    expect(warned.items[0]!.pagingWarning).toMatchObject({ reason: "page_size_clamped" });
    const h = await connectMcp(listFake({ ...warned, total: 1, offset: 0, limit: 200 }));
    try {
      const result = await h.client.callTool({ name: "list_data_sources", arguments: {} });
      const body = JSON.parse(resultText(result));
      expect(body.items[0].pagingWarning).toEqual(warned.items[0]!.pagingWarning);
    } finally {
      await h.close();
    }
    const h2 = await connectMcp(listFake({ ...cleanList(), total: 1, offset: 0, limit: 200 }));
    try {
      const body = JSON.parse(
        resultText(await h2.client.callTool({ name: "list_data_sources", arguments: {} })),
      );
      expect(body.items[0]).not.toHaveProperty("pagingWarning");
    } finally {
      await h2.close();
    }
  });
});

function contextApi(items: DataSourceResponse[]): HelioApi {
  const page = (xs: unknown[]) => ({ items: xs, total: xs.length, offset: 0, limit: 200 });
  const notFound = async (): Promise<never> => {
    throw new HelioApiError(404, "/x", "404 Not Found");
  };
  return {
    listDataSources: async () => page(items),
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

describe("get_workspace_context relays pagingWarning (HEL-1932)", () => {
  it.each([[false], [true]])(
    "carries the warning from the fixture (concise=%s)",
    async (concise) => {
      const warned = warningList();
      expect(warned.items[0]!.pagingWarning).toMatchObject({ reason: "page_size_clamped" });
      const context = await buildWorkspaceContext(contextApi(warned.items), undefined, concise);
      expect(context.dataSources[0]!.pagingWarning).toEqual(warned.items[0]!.pagingWarning);
    },
  );

  it.each([[false], [true]])("carries none for a clean source (concise=%s)", async (concise) => {
    const context = await buildWorkspaceContext(contextApi(cleanList().items), undefined, concise);
    expect(context.dataSources[0]).not.toHaveProperty("pagingWarning");
  });
});

// Runtime conformance (design D1): never `JSON.parse` assigned to a type (that is `any`).
interface SchemaDef {
  properties: Record<string, unknown>;
  required?: string[];
}
const runSchema = readJson("schemas/pipelines/pipeline-run-record.schema.json") as {
  $defs: Record<string, SchemaDef>;
};
const sourceSchema = readJson("schemas/sources/data-source.schema.json") as {
  $defs: Record<string, SchemaDef>;
};

function conforms(obj: object, def: SchemaDef): void {
  const keys = Object.keys(obj);
  for (const k of keys) expect(Object.keys(def.properties)).toContain(k);
  for (const r of def.required ?? []) expect(keys).toContain(r);
}

describe("paging types conform to the schemas (HEL-1932 design D1)", () => {
  it("every fixture truncation / pagingStop / pagingWarning sub-object conforms", () => {
    const records = [clamped(), pathMissing(), clean()];
    for (const r of records) {
      conforms(r.truncation as object, runSchema.$defs.RunTruncationRecord!);
      for (const s of r.truncation?.pagingStops ?? []) {
        conforms(s, runSchema.$defs.PagingStopResponse!);
      }
    }
    expect(warningList().items.some((s) => s.pagingWarning !== undefined)).toBe(true);
    for (const list of [warningList(), cleanList()]) {
      for (const s of list.items) {
        if (s.pagingWarning) conforms(s.pagingWarning, sourceSchema.$defs.PagingWarningResponse!);
      }
    }
  });

  it("the declared key lists equal the schema property sets", () => {
    const stopKeys = {
      dataSourceName: true,
      reason: true,
      rowsRead: true,
      message: true,
      requestedPageSize: true,
      returnedPageSize: true,
      path: true,
    } satisfies Record<keyof PagingStop, true>;
    const truncationKeys = {
      truncated: true,
      primaryAvailableRowCount: true,
      reads: true,
      notice: true,
      pagingStops: true,
    } satisfies Record<keyof RunTruncationRecord, true>;
    const warningKeys = {
      reason: true,
      message: true,
      observedAt: true,
    } satisfies Record<keyof PagingWarning, true>;
    const sorted = (o: object) => Object.keys(o).sort();
    expect(sorted(stopKeys)).toEqual(sorted(runSchema.$defs.PagingStopResponse!.properties));
    expect(sorted(truncationKeys)).toEqual(sorted(runSchema.$defs.RunTruncationRecord!.properties));
    expect(sorted(warningKeys)).toEqual(
      sorted(sourceSchema.$defs.PagingWarningResponse!.properties),
    );
  });
});

describe("tool descriptions name the paging signals (HEL-1932)", () => {
  async function descriptions(): Promise<Map<string, string>> {
    const h = await connectMcp(() => ({ status: 404, body: {} }));
    try {
      const { tools } = await h.client.listTools();
      return new Map(tools.map((t) => [t.name, t.description ?? ""]));
    } finally {
      await h.close();
    }
  }

  it("run_pipeline names pagingStops and the absent-versus-[] rule", async () => {
    const d = (await descriptions()).get("run_pipeline")!;
    expect(d).toContain("pagingStops");
    expect(d).toContain("page_size_clamped");
    expect(d).toContain("next_path_missing");
    expect(d).toMatch(/\[\] means none|\[\] = none/);
    expect(d).toMatch(/absent.*never.*none/i);
  });

  it.each(["list_data_sources", "get_workspace_context", "create_rest_data_source"])(
    "%s names pagingWarning",
    async (name) => {
      const d = (await descriptions()).get(name)!;
      expect(d).toContain("pagingWarning");
    },
  );
});
