/**
 * Data builders of the `buildWorkspaceContext` request-budget fixture (modes, index constants, step/history/failure
 * builders), split from `contextBudgetFixture.ts` (HEL-1945). That file re-exports the public names and keeps the
 * counting `fetch` (`createFixture`), which holds every `/api/` route template.
 */

export type ContextDetailsMode =
  /** serve the batched read for every pipeline */
  | "serve"
  /** older server: the route does not exist */
  | "404"
  /** the route fails with a non-404 status */
  | "500"
  /** serve it but omit the pipeline at index `MISSING_PIPELINE_INDEX` */
  | "missing-one";

/** HEL-1625: how `GET /api/pipelines/context-analyze` answers. Like `ContextDetailsMode`, plus `malformed`. */
export type ContextAnalyzeMode =
  /** serve the batched read for every pipeline whose analysis succeeds (the fake omits `ANALYZE_FAILS_INDEX`, as the backend omits a pipeline whose analysis fails) */
  | "serve"
  /** older server: the route does not exist */
  | "404"
  /** the route fails with a non-404 status */
  | "500"
  /** serve it but also omit the pipeline at index `MISSING_PIPELINE_INDEX` */
  | "missing-one"
  /** a 200 whose body has no `items` array */
  | "malformed";

export const MISSING_PIPELINE_INDEX = 12;
export const NEVER_RUN_INDEX = 4;
export const ZERO_STEP_INDEX = 9;
export const ANALYZE_FAILS_INDEX = 6;
export const PIPELINE_COUNT = 55;
export const OUTPUTS_PER_PIPELINE = 2;
export const DASHBOARD_ID = "d-1";

export const pid = (i: number): string => `p-${i}`;
export const branched = (i: number): boolean => i % 5 === 0;
/** Output j=0 of every third pipeline is placed on the one dashboard. `placedBelow` (HEL-1625) keeps the
 *  placements of a larger fixture to the first pipelines, so Op and D stay fixed as P grows. */
export const placedWith =
  (placedBelow: number) =>
  (i: number, j: number): boolean =>
    j === 0 && i % 3 === 0 && i < placedBelow;
export const outputId = (i: number, j: number): string => `o-${i * 10 + j}`;

interface FixtureStep {
  id: string;
  type: string;
  position: number;
  config: Record<string, unknown>;
  parentStepId?: string;
  /** Only parentless (root-level) steps carry a root id: V98's CHECK `(parent_step_id IS NULL) =
   *  (root_id IS NOT NULL)`, so `GET /steps` omits it for every child step. */
  rootId?: string;
}

function shapedSteps(i: number): FixtureStep[] {
  if (i === ZERO_STEP_INDEX) return [];
  if (branched(i)) {
    // two roots; root a has a trunk step with two children (a branch), root b a single step
    return [
      { id: `s-${i}-1`, type: "filter", position: 0, config: { f: 1 }, rootId: `r-${i}-a` },
      {
        id: `s-${i}-2`,
        type: "sort",
        position: 1,
        config: {},
        parentStepId: `s-${i}-1`,
      },
      {
        id: `s-${i}-3`,
        type: "group",
        position: 1,
        config: {},
        parentStepId: `s-${i}-1`,
      },
      { id: `s-${i}-4`, type: "limit", position: 0, config: {}, rootId: `r-${i}-b` },
    ];
  }
  return [
    { id: `s-${i}-1`, type: "filter", position: 0, config: {}, rootId: `r-${i}-a` },
    {
      id: `s-${i}-2`,
      type: "sort",
      position: 1,
      config: {},
      parentStepId: `s-${i}-1`,
    },
  ];
}

/** `GET /api/pipelines/:id/steps` elements as the backend serializes them (HEL-1619 seam: the schema
 *  requires the whole wire shape, not just the fields the context serializer reads). */
export function stepsFor(i: number) {
  return shapedSteps(i).map((s) => ({
    pipelineId: pid(i),
    createdAt: "2026-10-01T00:00:00Z",
    updatedAt: "2026-10-01T00:00:00Z",
    enabled: true,
    ...s,
  }));
}

function failure(kind: string, field: string, severity: string, message: string) {
  return { kind, field, severity, message };
}

/** Newest-first run history. Pipeline `NEVER_RUN_INDEX` has none; `i % 4 === 1` has a newer run
 *  with two failures (and an older one with one); the rest are clean. */
export function historyFor(i: number) {
  if (i === NEVER_RUN_INDEX) return [];
  const base = (n: number, assertions: unknown) => ({
    id: `run-${i}-${n}`,
    pipelineId: pid(i),
    status: "succeeded",
    startedAt: `2026-10-0${n === 0 ? 2 : 1}T10:00:00Z`,
    completedAt: `2026-10-0${n === 0 ? 2 : 1}T10:00:05Z`,
    rowCount: 10,
    assertions,
  });
  if (i % 4 === 1) {
    return [
      base(0, {
        passed: 3,
        warnFailed: 1,
        errorFailed: 1,
        failures: [
          failure("not_null", "amount", "error", "amount is null in 4 rows"),
          failure("range", "score", "warn", "score above 100"),
        ],
      }),
      base(1, {
        passed: 4,
        warnFailed: 0,
        errorFailed: 1,
        failures: [failure("unique", "id", "error", "duplicate ids")],
      }),
    ];
  }
  return [
    base(0, { passed: 2, warnFailed: 0, errorFailed: 0, failures: [] }),
    base(1, { passed: 2, warnFailed: 0, errorFailed: 0, failures: [] }),
  ];
}
