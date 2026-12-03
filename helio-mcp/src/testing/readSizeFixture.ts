/**
 * HEL-1765: a ticket-scale fake Helio workspace (about 40 data sources, 70 pipelines, one 200-row dataset) for
 * the bounded-read size tests. Per-entity fidelity is tuned so the BASE (pre-bound) default responses land within
 * +-25% of the ticket's measured sizes: list_data_sources 87K, list_pipelines 57K, get_dataset_rows 63K and
 * get_workspace_context (concise) 178K characters.
 *
 * It is a `HelioApi` fake (not an HTTP stub): the tools under test are driven through the in-memory MCP client, so
 * the real tool handlers run; only the HTTP layer is replaced. The fake honours `limit`/`offset`/`tag` (sources),
 * `tag` (pipelines) and `cursor`/`limit` (rows, `seq > cursor`, server default 200, max 500) exactly like the backend.
 */

import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "../server.js";
import type { HelioApi } from "../helioApi.js";
import type {
  AgentMemoryEntryResponse,
  DataSourceResponse,
  OutputPanelPlacementResponse,
  OutputResponse,
  OutputsResponse,
  Paged,
  PipelineAnalyzeResponse,
  PipelineRunRecordResponse,
  PipelineShapeCatalogEntryResponse,
  PipelineSummaryResponse,
  RowResponseRow,
} from "../types.js";
import { notFound } from "./contextFakeApi.js";

export const TICKET_SOURCE_COUNT = 40;
export const TICKET_PIPELINE_COUNT = 70;
export const TICKET_ROW_COUNT = 200;
/** The dataset source the fake serves rows for. */
export const ROWS_SOURCE_ID = "dsrc-rows-0001";
/** First row `seq` is not 1 and steps by 3, so a cursor can never be confused with a row index. */
export const rowSeq = (i: number): number => (i + 1) * 3;

const COLS_PER_SOURCE = 14;
const STEPS_PER_PIPELINE = 2;
const OUTPUT_SCHEMA_WIDTH = 3;
const ROW_COLUMNS = 10;

const uuid = (prefix: string, n: number): string => {
  const h = (n + 1).toString(16).padStart(12, "0");
  return `${prefix.slice(0, 8).padEnd(8, "a")}-${h.slice(0, 4)}-4${h.slice(4, 7)}-8${h.slice(7, 10)}-${h}`;
};

const COLUMN_NAMES = [
  "player_id",
  "player_full_name",
  "team_abbreviation",
  "game_week",
  "season_year",
  "position_primary",
  "snap_count_offense",
  "targets_total",
  "receiving_yards",
  "rushing_yards",
  "fantasy_points_ppr",
  "ownership_percentage",
  "injury_status_code",
  "last_updated_timestamp",
];
const TYPES = ["string", "number", "boolean", "timestamp"];

export function sourceId(i: number): string {
  return uuid("dsrc", i);
}
export function pipelineId(i: number): string {
  return uuid("pipe", i);
}

function sourceFields(count: number) {
  return Array.from({ length: count }, (_, i) => {
    const name = COLUMN_NAMES[i % COLUMN_NAMES.length]! + (i >= COLUMN_NAMES.length ? `_${i}` : "");
    return {
      name,
      displayName: name.replace(/_/g, " "),
      dataType: TYPES[i % TYPES.length]!,
      nullable: i % 3 === 0,
    };
  });
}

export interface ReadSizeWorkspace {
  api: HelioApi;
  sources: DataSourceResponse[];
  pipelines: PipelineSummaryResponse[];
  rows: RowResponseRow[];
}

export interface ReadSizeOptions {
  sources?: number;
  pipelines?: number;
  rows?: number;
  /** Number of dashboards (a non-paged context section); inflates the structural floor. */
  dashboards?: number;
  /** Characters of padding added to one source's name, to make a single entity exceed the cap. */
  oversizedSourceChars?: number;
  /** Characters of padding added to one pipeline's name. */
  oversizedPipelineChars?: number;
  /** Characters of padding added to one row's data. */
  oversizedRowChars?: number;
  /** The context's own source fetch is 200; when `sources` exceeds it the fake still honours the paging args. */
}

/** Builds the fake workspace and the `HelioApi` over it. */
export function buildReadSizeWorkspace(opts: ReadSizeOptions = {}): ReadSizeWorkspace {
  const sourceCount = opts.sources ?? TICKET_SOURCE_COUNT;
  const pipelineCount = opts.pipelines ?? TICKET_PIPELINE_COUNT;
  const rowCount = opts.rows ?? TICKET_ROW_COUNT;

  const sources: DataSourceResponse[] = Array.from({ length: sourceCount }, (_, i) => ({
    id: sourceId(i),
    name:
      `Weekly Fantasy Player Stats — Ingest ${i + 1}` +
      (i === 0 && opts.oversizedSourceChars ? "x".repeat(opts.oversizedSourceChars) : ""),
    type: "csv",
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    tag: i % 2 === 0 ? "fantasy-football" : "scratch",
    inferredSchema: sourceFields(COLS_PER_SOURCE),
  })) as DataSourceResponse[];

  const pipelines: PipelineSummaryResponse[] = Array.from({ length: pipelineCount }, (_, i) => ({
    id: pipelineId(i),
    name:
      `Top Waiver Wire Targets by Position — Week ${i + 1}` +
      (i === 0 && opts.oversizedPipelineChars ? "x".repeat(opts.oversizedPipelineChars) : ""),
    roots: [0, 1, 2].map((r) => ({
      id: uuid("root", i * 3 + r),
      dataSourceId: sources[(i + r) % sourceCount]?.id ?? sourceId(0),
      dataSourceName: sources[(i + r) % sourceCount]?.name ?? "n/a",
    })),
    lastRunStatus: "success",
    lastRunAt: "2026-09-02T04:15:33.291Z",
    lastRunRowCount: 1843,
    tag: i % 2 === 0 ? "fantasy-football" : "scratch",
  }));

  const rows: RowResponseRow[] = Array.from({ length: rowCount }, (_, i) => ({
    id: uuid("rowr", i),
    seq: rowSeq(i),
    updatedAt: "2026-09-02T04:15:33.291Z",
    data: [
      ...Array.from({ length: ROW_COLUMNS - 1 }, (_c, c) =>
        c % 2 === 0 ? `value-${i}-${c}-text` : i * 13 + c,
      ),
      i === 0 && opts.oversizedRowChars ? "x".repeat(opts.oversizedRowChars) : "ok",
    ],
  }));

  const steps = new Map<string, Array<Record<string, unknown>>>();
  const analyze = new Map<string, PipelineAnalyzeResponse>();
  const outputs: OutputResponse[] = [];
  const placements = new Map<string, OutputPanelPlacementResponse[]>();
  pipelines.forEach((p, i) => {
    const stepList = Array.from({ length: STEPS_PER_PIPELINE }, (_, s) => ({
      id: uuid("step", i * 100 + s),
      type: ["filter", "aggregate", "sort"][s % 3]!,
      position: s,
      parentStepId: s === 0 ? null : uuid("step", i * 100 + s - 1),
      rootId: p.roots[0]!.id,
    }));
    steps.set(p.id, stepList);
    analyze.set(p.id, {
      id: p.id,
      name: p.name,
      sourceSchemas: [
        { rootId: p.roots[0]!.id, dataSourceName: p.roots[0]!.dataSourceName, sourceSchema: [] },
      ],
      steps: stepList.map((s, si) => ({
        id: s.id as string,
        position: s.position,
        type: s.type as string,
        config: {},
        inputSchema: [],
        outputSchema: sourceFields(12 - si * 3).map((f) => ({ name: f.name, type: f.dataType })),
        validationError: null,
      })),
      costVerdict: { autoRunnable: true, stepCount: stepList.length, reasons: [], canRun: true },
      warnings: [],
      callerRole: "owner",
    } as unknown as PipelineAnalyzeResponse);
    const oid = uuid("outp", i);
    outputs.push({
      id: oid,
      pipelineId: p.id,
      nodeStepId: stepList[STEPS_PER_PIPELINE - 1]!.id as string,
      ownerId: uuid("ownr", 0),
      name: `Top 15 Waiver Targets ${i + 1}`,
      kind: "table",
      config: {},
      schema: sourceFields(OUTPUT_SCHEMA_WIDTH).map((f) => ({ name: f.name, type: f.dataType })),
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
    } as unknown as OutputResponse);
    placements.set(oid, [{ dashboardId: uuid("dash", 0), panelId: uuid("panl", i) }]);
  });

  const dashboards = Array.from({ length: opts.dashboards ?? 0 }, (_, i) => ({
    id: uuid("dash", i),
    name: `Dashboard ${i + 1} ${"d".repeat(40)}`,
    layout: { lg: [], md: [], sm: [], xs: [] },
  }));

  const page = <T>(items: T[], offset = 0, limit = 200, total = items.length): Paged<T> => ({
    items,
    total,
    offset,
    limit,
  });

  const api = {
    listDataSources: async (limit = 200, offset = 0, tag?: string) => {
      const filtered = tag === undefined ? sources : sources.filter((s) => s.tag === tag);
      return page(filtered.slice(offset, offset + limit), offset, limit, filtered.length);
    },
    listDashboards: async () => page(dashboards),
    listPipelines: async (tag?: string) =>
      tag === undefined ? pipelines : pipelines.filter((p) => p.tag === tag),
    listPipelineShapes: async () => [] as PipelineShapeCatalogEntryResponse[],
    analyzePipeline: async (id: string) => {
      const found = analyze.get(id);
      if (!found) throw new Error(`no fixture analyze for ${id}`);
      return found;
    },
    listPipelineSteps: async (id: string) => steps.get(id) ?? [],
    getPipelineContextDetails: notFound,
    getPipelineContextAnalyze: notFound,
    getPipelineRunHistory: async () => [] as PipelineRunRecordResponse[],
    listAllOutputs: async (limit: number, offset: number) =>
      ({
        items: outputs.slice(offset, offset + limit),
        total: outputs.length,
        offset,
        limit,
      }) as OutputsResponse & Paged<OutputResponse>,
    listOutputPanels: async (id: string) => placements.get(id) ?? [],
    getAgentPreferences: async () => ({ extras: {} }),
    listAgentMemory: async () => [] as AgentMemoryEntryResponse[],
    listConnectorInstances: async () => [],
    getDatasetRows: async (_id: string, cursor?: number, limit = 200) => {
      const effective = Math.min(limit, 500);
      const after = cursor === undefined ? rows : rows.filter((r) => r.seq > cursor);
      const kept = after.slice(0, effective);
      const hasMore = after.length > effective;
      return {
        rows: kept,
        ...(hasMore ? { nextCursor: kept[kept.length - 1]!.seq } : {}),
        total: rows.length,
      };
    },
  } as unknown as HelioApi;

  return { api, sources, pipelines, rows };
}

/** Calls one registered tool over an in-memory MCP client; returns the exact text block and the error flag. */
export async function callToolText(
  api: HelioApi,
  name: string,
  args: Record<string, unknown> = {},
): Promise<{ text: string; isError: boolean }> {
  const server = createServer(api);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    const result = await client.callTool({ name, arguments: args });
    const content = result.content as Array<{ type: string; text: string }>;
    return {
      text: content.find((c) => c.type === "text")?.text ?? "",
      isError: Boolean(result.isError),
    };
  } finally {
    await client.close();
    await server.close();
  }
}

/** Reads the `helio://workspace/context` resource over an in-memory MCP client; returns its exact text. */
export async function readContextResourceText(api: HelioApi): Promise<string> {
  const server = createServer(api);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    const result = await client.readResource({ uri: "helio://workspace/context" });
    const first = result.contents[0] as { text?: string } | undefined;
    return first?.text ?? "";
  } finally {
    await client.close();
    await server.close();
  }
}

/** The advertised tool descriptions by name. */
export async function toolDescriptions(api: HelioApi): Promise<Record<string, string>> {
  const server = createServer(api);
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

/** The advertised description of the `helio://workspace/context` resource. */
export async function contextResourceDescription(api: HelioApi): Promise<string> {
  const server = createServer(api);
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const client = new Client({ name: "test-client", version: "0.0.0" });
  await Promise.all([server.connect(serverTransport), client.connect(clientTransport)]);
  try {
    const { resources } = await client.listResources();
    return resources.find((r) => r.uri === "helio://workspace/context")?.description ?? "";
  } finally {
    await client.close();
    await server.close();
  }
}
