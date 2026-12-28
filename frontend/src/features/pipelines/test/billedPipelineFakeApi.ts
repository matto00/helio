// HEL-2288: a fake server behind `httpClient` for the billed-source page tests. Every service the page uses goes through it,
// so its log is what the page really sends. `sent` lines keep the ids, and the query keys that change the meaning.

import { httpClient } from "../../../services/httpClient";
import type { DataSource, SourceSample } from "../../sources/types/dataSource";
import { analyzeFor, makeOutput, wireStep } from "../ui/pipelineSpineTestKit";
import type { Output } from "../types/output";
import type { PipelineCallerRole, PipelineStep, PipelineSummary } from "../types/pipelineStep";

export const source = (id: string, name: string, type: string, extra: object = {}) =>
  ({ id, name, type, ownerId: "u-1", inferredSchema: [], ...extra }) as unknown as DataSource;

export const BQ = source("bq", "events", "bigquery", { billedPerRead: true });
export const CSV = source("csv", "regions", "csv");

export const rootOf = (id: string, s: DataSource) => ({
  id,
  dataSourceId: s.id,
  dataSourceName: s.name,
});

export const sampleOf = (names: string[], over: Partial<SourceSample> = {}): SourceSample => ({
  rows: names.map((name, i) => ({ name, n: { $int: i } })),
  capturedAt: new Date().toISOString(),
  sourceRowCount: names.length,
  truncated: false,
  live: true,
  ...over,
});

export const limitStep = (id: string, count: number, extra: Partial<PipelineStep> = {}) =>
  wireStep(id, "limit", { count }, { rootId: "r1", ...extra });

export const joinStep = (id: string, sourceId: string, extra: Partial<PipelineStep> = {}) =>
  wireStep(
    id,
    "join",
    {
      joinKey: "name",
      joinType: "left",
      secondaryInput: { kind: "source", dataSourceId: sourceId },
    } as PipelineStep["config"],
    { rootId: "r1", ...extra },
  );

export const outputOn = (id: string, name: string, node: Partial<Output>) =>
  makeOutput(id, name, { nodeStepId: undefined, ...node });

export interface FakeOptions {
  roots: { id: string; dataSourceId: string; dataSourceName: string }[];
  steps: PipelineStep[];
  sources?: DataSource[];
  outputs?: Output[];
  billedSourceIds?: string[];
  callerRole?: PipelineCallerRole;
  /** Whether a run has saved the Outputs' rows (none, when it has). */
  materialized?: boolean;
}

export interface FakeApi {
  pipeline: PipelineSummary;
  sources: DataSource[];
  /** Every request, in order. */
  sent: string[];
  /** The next sample answers by source id: a sample, an error message, or a promise the test settles. */
  samples: Record<string, SourceSample | string | Promise<SourceSample>>;
  sampleRequests: () => string[];
  /** Requests that read a source without being asked. */
  unaskedReads: () => string[];
}

const fail = (status: number, data: unknown) =>
  Promise.reject({ isAxiosError: true, response: { status, data } });
const ok = (data: unknown) => Promise.resolve({ data });

export function installFakeApi(options: FakeOptions): FakeApi {
  const sources = options.sources ?? [BQ, CSV];
  const billed = options.billedSourceIds ?? [BQ.id];
  const pipeline: PipelineSummary = {
    id: "pipe-1",
    name: "Revenue rollup",
    roots: options.roots,
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
    ownerId: "u-1",
    fingerprint: "fp",
    ...(billed.length > 0 ? { billedSourceIds: billed } : {}),
  };
  const api: FakeApi = {
    pipeline,
    sources,
    sent: [],
    samples: {
      bq: sampleOf(["north", "south"]),
      csv: sampleOf(["north", "east"]),
    },
    sampleRequests: () => api.sent.filter((l) => l.includes("/sample")),
    unaskedReads: () =>
      api.sent.filter(
        (l) =>
          /\/preview(\?|$)/.test(l) ||
          billed.some((id) => l === `GET /api/data-sources/${id}/sample?pipelineId=pipe-1`) ||
          billed.some((id) => l === `GET /api/data-sources/${id}/sample`),
      ),
  };
  const outputs = options.outputs ?? [];

  const get = (url: string): Promise<{ data: unknown }> => {
    const path = url.split("?")[0];
    const sample = /^\/api\/data-sources\/([^/]+)\/sample$/.exec(path);
    if (sample) {
      const answer = api.samples[sample[1]];
      if (typeof answer === "string") return fail(502, { message: answer });
      return Promise.resolve(answer).then((data) => ({ data }));
    }
    if (path === "/api/data-sources") return ok({ items: api.sources, total: api.sources.length });
    if (path === "/api/pipelines/pipe-1") {
      return ok(
        url.includes("definition=true")
          ? { ...api.pipeline, definition: { steps: options.steps, outputs } }
          : api.pipeline,
      );
    }
    if (path === "/api/pipelines/pipe-1/steps") return ok(options.steps);
    if (path === "/api/pipelines/pipe-1/analyze") {
      return ok(analyzeFor(options.steps, { callerRole: options.callerRole ?? "owner" }));
    }
    if (path === "/api/pipelines/pipe-1/outputs") return ok({ items: outputs });
    // Only a node without a billed read is previewed by the server.
    if (path.endsWith("/preview")) {
      return ok({ rows: [{ name: "from-server" }], rowCount: 1, stepRowCounts: {} });
    }
    if (path.endsWith("/capabilities")) return ok({ columns: [], capabilities: {} });
    if (path.endsWith("/panels")) return ok([]);
    if (path.endsWith("/rows")) {
      return ok({ items: [], total: 0, materialized: options.materialized ?? false });
    }
    if (path.endsWith("/history")) return ok({ points: [] });
    if (path === "/api/pipeline-step-catalog" || path === "/api/pipeline-shapes") {
      return ok({ items: [] });
    }
    return fail(404, {});
  };

  jest.mocked(httpClient.get).mockImplementation(((url: string, config?: { params?: object }) => {
    // The draft save and its Undo read the pipeline with its definition, asked as a param rather than in the URL.
    const full = config?.params && "definition" in config.params ? `${url}?definition=true` : url;
    api.sent.push(`GET ${full}`);
    return get(full);
  }) as never);
  jest.mocked(httpClient.post).mockImplementation(((url: string, body: { name?: string }) => {
    api.sent.push(`POST ${url}`);
    // A save and run that answers with the definition as it was, its Undo, and a new Output.
    if (url === "/api/pipelines/pipe-1/draft/save") {
      const definition = { steps: options.steps, outputs, roots: options.roots };
      const saved = { fingerprint: "fp2", definition, applicationId: "app-1" };
      return ok({ saved, run: { started: true, runId: "r1", status: "succeeded" } });
    }
    if (url === "/api/patch-sets/app-1/undo") return ok({ edits: [] });
    if (url === "/api/pipelines/pipe-1/outputs") {
      return ok(outputOn("added", body.name ?? "", { nodeStepId: options.steps[0]?.id }));
    }
    return ok({});
  }) as never);
  jest.mocked(httpClient.patch).mockImplementation(((url: string, body: { name?: string }) => {
    api.sent.push(`PATCH ${url}`);
    if (url === "/api/pipelines/pipe-1") {
      api.pipeline = { ...api.pipeline, name: body.name ?? api.pipeline.name };
      return ok(api.pipeline);
    }
    return ok({ ...outputs.find((o) => url.endsWith(o.id)) });
  }) as never);
  return api;
}
