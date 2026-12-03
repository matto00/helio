/**
 * The 25-source/43-pipeline realistic-fidelity fixture of `context.realistic.test.ts`, split out of it (HEL-1765) to keep
 * that file under the ~400-line budget; moved verbatim.
 */

import { HelioApi } from "../helioApi.js";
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
} from "../types.js";
import { notFound, emptyPage, page } from "./contextFakeApi.js";

/**
 * HEL-865 tasks.md 6.1: promoted from the throwaway measurement probe
 * (`hel865Fidelity.probe.test.ts`, deleted by this change) into the permanent
 * realistic-fidelity fixture — ~60 columns/source, ~7 steps/pipeline,
 * populated `laneTree`, Output schemas and placements, 36-char UUID ids.
 * Supersedes the prior 25/43 fixture here, which measured a shape (10
 * cols/source, 1 step/pipeline, empty `laneTree`) no live workspace returns
 * (design.md D1) and so could not prove the fix it certified.
 */
function uuid(prefix: string, n: number): string {
  const h = (n + 1).toString(16).padStart(12, "0");
  return `${prefix.slice(0, 8).padEnd(8, "a")}-${h.slice(0, 4)}-4${h.slice(4, 7)}-8${h.slice(7, 10)}-${h}`;
}

const REALISTIC_COLUMN_NAMES = [
  "player_id",
  "player_full_name",
  "team_abbreviation",
  "opponent_abbreviation",
  "game_week",
  "season_year",
  "position_primary",
  "position_secondary",
  "snap_count_offense",
  "snap_share_pct",
  "targets_total",
  "receptions_total",
  "receiving_yards",
  "receiving_touchdowns",
  "air_yards_total",
  "yards_after_catch",
  "rushing_attempts",
  "rushing_yards",
  "rushing_touchdowns",
  "fumbles_lost",
  "passing_attempts",
  "passing_completions",
  "passing_yards",
  "passing_touchdowns",
  "interceptions_thrown",
  "sacks_taken",
  "red_zone_targets",
  "red_zone_carries",
  "goal_line_carries",
  "two_point_conversions",
  "fantasy_points_ppr",
  "fantasy_points_standard",
  "fantasy_points_half_ppr",
  "projected_points_ppr",
  "projection_source_name",
  "ownership_percentage",
  "start_percentage",
  "roster_status_label",
  "injury_status_code",
  "injury_body_part",
  "practice_participation",
  "depth_chart_order",
  "opponent_defense_rank",
  "opponent_points_allowed",
  "home_or_away_flag",
  "game_kickoff_timestamp",
  "weather_temperature_f",
  "weather_wind_mph",
  "weather_precipitation",
  "stadium_surface_type",
  "vegas_implied_team_total",
  "vegas_spread_value",
  "vegas_over_under",
  "team_pace_seconds_per_play",
  "team_pass_rate_over_expected",
  "coordinator_scheme_label",
  "last_updated_timestamp",
  "ingest_batch_identifier",
  "source_record_checksum",
  "data_quality_flag",
]; // 60 realistic column names -- see design.md "measurement that motivates every decision"
const REALISTIC_TYPES = ["string", "number", "boolean", "timestamp"];

function realisticSchemaFields(
  count: number,
): Array<{ name: string; displayName: string; dataType: string; nullable: boolean }> {
  return Array.from({ length: count }, (_, i) => {
    const name =
      REALISTIC_COLUMN_NAMES[i % REALISTIC_COLUMN_NAMES.length] +
      (i >= REALISTIC_COLUMN_NAMES.length ? `_${i}` : "");
    return {
      name,
      displayName: name.replace(/_/g, " "),
      dataType: REALISTIC_TYPES[i % REALISTIC_TYPES.length]!,
      nullable: i % 3 === 0,
    };
  });
}

function realisticOutSchema(count: number): Array<{ name: string; type: string }> {
  return realisticSchemaFields(count).map((f) => ({ name: f.name, type: f.dataType }));
}

/** HEL-1765: a budget far above the fixture, so a test that inspects per-entity detail (not paging) sees every entity. */
export const BIG_BUDGET = 50_000_000;

export const REALISTIC_SOURCES = 25;

export const REALISTIC_PIPELINES = 43;

export const REALISTIC_COLS_PER_SOURCE = 60; // field report's ~60-column source
const REALISTIC_STEPS_PER_PIPELINE = 7; // field report / realistic authored pipeline depth
const REALISTIC_OP_KINDS = [
  "filter",
  "aggregate",
  "join",
  "computed_field",
  "sort",
  "limit",
  "cast",
];

/** Step output widths narrow down the pipeline (filter keeps all 60, aggregate/project narrow). */
export const REALISTIC_STEP_WIDTHS = [60, 60, 44, 32, 24, 18, 12];

interface RealisticFixture {
  sources: DataSourceResponse[];
  pipelines: PipelineSummaryResponse[];
  outputs: OutputResponse[];
  steps: Map<
    string,
    Array<{
      id: string;
      type: string;
      position: number;
      parentStepId: string | null;
      rootId: string;
    }>
  >;
  analyze: Map<string, PipelineAnalyzeResponse>;
  placements: Map<string, OutputPanelPlacementResponse[]>;
}

/** Builds the 25-source/43-pipeline realistic-fidelity fixture (design.md's measured 465,036-byte
 *  case). One Output bound to the pipeline's LAST step per pipeline (so `laneTree`'s `outputIds`
 *  populate), one placement per Output, a real `getPipeline` (unlike the old thin fixture's fake,
 *  which lacked one and silently degraded `laneTree` to `[]` -- HEL-865 task 6.9). */
export function buildRealisticFixture(): RealisticFixture {
  const sources: DataSourceResponse[] = Array.from({ length: REALISTIC_SOURCES }, (_, i) => ({
    id: uuid("dsrc", i),
    name: `Weekly Fantasy Player Stats — Ingest ${i + 1}`,
    type: "csv",
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    tag: "fantasy-football",
    inferredSchema: realisticSchemaFields(REALISTIC_COLS_PER_SOURCE),
  }));

  const pipelines: PipelineSummaryResponse[] = Array.from(
    { length: REALISTIC_PIPELINES },
    (_, i) => ({
      id: uuid("pipe", i),
      name: `Top Waiver Wire Targets by Position — Week ${i + 1}`,
      roots: [
        {
          id: uuid("root", i),
          dataSourceId: sources[i % REALISTIC_SOURCES]!.id,
          dataSourceName: sources[i % REALISTIC_SOURCES]!.name,
        },
      ],
      lastRunStatus: "success",
      lastRunAt: "2026-09-02T04:15:33.291Z",
      lastRunRowCount: 1843,
      tag: "fantasy-football",
    }),
  );

  const steps = new Map<
    string,
    Array<{
      id: string;
      type: string;
      position: number;
      parentStepId: string | null;
      rootId: string;
    }>
  >();
  const analyze = new Map<string, PipelineAnalyzeResponse>();
  for (let i = 0; i < REALISTIC_PIPELINES; i++) {
    const p = pipelines[i]!;
    const stepList = Array.from({ length: REALISTIC_STEPS_PER_PIPELINE }, (_, s) => ({
      id: uuid("step", i * 100 + s),
      type: REALISTIC_OP_KINDS[s % REALISTIC_OP_KINDS.length]!,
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
        id: s.id,
        position: s.position,
        type: s.type,
        config: {},
        inputSchema: [],
        outputSchema: realisticOutSchema(REALISTIC_STEP_WIDTHS[si % REALISTIC_STEP_WIDTHS.length]!),
        validationError: null,
      })),
      costVerdict: { autoRunnable: true, stepCount: stepList.length, reasons: [], canRun: true },
      warnings: [],
      callerRole: "owner",
    });
  }

  const outputs: OutputResponse[] = [];
  const placements = new Map<string, OutputPanelPlacementResponse[]>();
  let oi = 0;
  for (let i = 0; i < REALISTIC_PIPELINES; i++) {
    const p = pipelines[i]!;
    const n = (i % 3) + 1; // 1-3 outputs per pipeline
    const pipelineSteps = steps.get(p.id)!;
    for (let k = 0; k < n; k++) {
      const id = uuid("outp", oi);
      const boundStep = pipelineSteps[REALISTIC_STEPS_PER_PIPELINE - 1 - k] ?? pipelineSteps[0]!;
      outputs.push({
        id,
        pipelineId: p.id,
        nodeStepId: boundStep.id,
        ownerId: uuid("ownr", 0),
        name: `Top 15 Waiver Targets (${REALISTIC_OP_KINDS[k % REALISTIC_OP_KINDS.length]}) ${i + 1}`,
        kind: "table",
        config: {},
        schema: realisticOutSchema(14),
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-01T00:00:00Z",
      });
      placements.set(id, [{ dashboardId: uuid("dash", 0), panelId: uuid("panl", oi) }]);
      oi++;
    }
  }
  return { sources, pipelines, outputs, steps, analyze, placements };
}

export function realisticFakeApi(f: RealisticFixture): HelioApi {
  return {
    listDataSources: async () => page(f.sources),
    listDashboards: async () => emptyPage(),
    listPipelines: async () => f.pipelines,
    listPipelineShapes: async () => [] as PipelineShapeCatalogEntryResponse[],
    analyzePipeline: async (id: string) => {
      const found = f.analyze.get(id);
      if (!found) throw new Error(`no fixture analyze for ${id}`);
      return found;
    },
    listPipelineSteps: async (id: string) => f.steps.get(id) ?? [],
    getPipelineContextDetails: notFound,
    getPipelineContextAnalyze: notFound,
    getPipelineRunHistory: async () => [] as PipelineRunRecordResponse[],
    listAllOutputs: async (limit: number, offset: number) => {
      const slice = f.outputs.slice(offset, offset + limit);
      return { items: slice, total: f.outputs.length, offset, limit } as OutputsResponse &
        Paged<OutputResponse>;
    },
    listOutputPanels: async (id: string) => f.placements.get(id) ?? [],
    getAgentPreferences: async () => ({ extras: {} }),
    listAgentMemory: async () => [] as AgentMemoryEntryResponse[],
    listConnectorInstances: async () => [],
  } as unknown as HelioApi;
}
