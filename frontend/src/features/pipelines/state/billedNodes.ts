// HEL-2288 (design.md D2): what one node of a pipeline reads. A node reads the roots its dependency closure starts from and
// the source input of every ENABLED join, union or lookup in that closure. The server holds the same rule
// (`BilledNodeReads`); `shared-test-fixtures/billed-source-editor/nodes.json` is tested on both sides. Which sources are billed
// is never decided here: the caller passes the ids in.

export interface RuleStep {
  id: string;
  parentStepId?: string | null;
  rootId?: string | null;
  enabled?: boolean;
  config: unknown;
}

export interface RuleRoot {
  id: string;
  dataSourceId: string;
}

export interface NodeReads {
  /** The sources of the roots the node's closure starts from. */
  rootSourceIds: string[];
  /** The source inputs of the enabled join, union and lookup steps in the closure. */
  joinedSourceIds: string[];
}

interface SecondaryInput {
  kind?: unknown;
  dataSourceId?: unknown;
  stepId?: unknown;
}

const secondaryOf = (config: unknown): SecondaryInput | undefined =>
  (config as { secondaryInput?: SecondaryInput } | null | undefined)?.secondaryInput;

const unique = (ids: (string | undefined)[]): string[] => [
  ...new Set(ids.filter((id): id is string => typeof id === "string" && id !== "")),
];

/** The step and everything it depends on: its parents and the lanes its closure's steps rejoin. A disabled step still passes
 *  its input on, so it stays part of the closure. */
export function closureOf<T extends RuleStep>(stepId: string, steps: readonly T[]): T[] {
  const byId = new Map(steps.map((s) => [s.id, s]));
  const seen = new Set<string>();
  const queue = [stepId];
  const out: T[] = [];
  while (queue.length > 0) {
    const id = queue.pop() as string;
    const step = byId.get(id);
    if (step === undefined || seen.has(id)) continue;
    seen.add(id);
    out.push(step);
    if (step.parentStepId) queue.push(step.parentStepId);
    const lane = secondaryOf(step.config);
    if (lane?.kind === "lane" && typeof lane.stepId === "string") queue.push(lane.stepId);
  }
  return out;
}

export function readsOfStep(
  stepId: string,
  roots: readonly RuleRoot[],
  steps: readonly RuleStep[],
): NodeReads {
  const closure = closureOf(stepId, steps);
  const sourceOfRoot = new Map(roots.map((r) => [r.id, r.dataSourceId]));
  return {
    // A parentless step with no recorded root belongs to the first root, as the engine resolves it.
    rootSourceIds: unique(
      closure
        .filter((s) => !s.parentStepId)
        .map((s) => sourceOfRoot.get(s.rootId ?? roots[0]?.id ?? "")),
    ),
    joinedSourceIds: unique(
      closure
        .filter((s) => s.enabled !== false)
        .map((s) => secondaryOf(s.config))
        .map((si) => (si?.kind === "source" ? (si.dataSourceId as string | undefined) : undefined)),
    ),
  };
}

/** The reads of a root-bound node (an Output on the source itself). */
export function readsOfRoot(rootId: string, roots: readonly RuleRoot[]): NodeReads {
  return {
    rootSourceIds: unique([roots.find((r) => r.id === rootId)?.dataSourceId]),
    joinedSourceIds: [],
  };
}

export const sourcesOfReads = (reads: NodeReads): string[] =>
  unique([...reads.rootSourceIds, ...reads.joinedSourceIds]);

/** Every billed node of the pipeline (step ids and root ids), with what it reads. */
export function billedNodeReads(
  roots: readonly RuleRoot[],
  steps: readonly RuleStep[],
  billed: ReadonlySet<string>,
): Map<string, NodeReads> {
  const out = new Map<string, NodeReads>();
  if (billed.size === 0) return out;
  const add = (id: string, reads: NodeReads) => {
    if (sourcesOfReads(reads).some((s) => billed.has(s))) out.set(id, reads);
  };
  for (const root of roots) add(root.id, readsOfRoot(root.id, roots));
  for (const step of steps) add(step.id, readsOfStep(step.id, roots, steps));
  return out;
}
