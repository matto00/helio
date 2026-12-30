// Reads ci.yml for the jobs a run lists, as GitHub displays them, and compares them with what a selection asks for
// (R9). A shape this parser does not know throws, which the decision treats as doubt.
import { load } from "js-yaml";
import { JOB_FLAG } from "../ci-select/plan.mjs";

// Jobs that exist for pushes to main only: a PR run lists them as `skipped`, or not at all if it is older than them.
export const MAIN_ONLY_JOBS = ["reuse", "main-caches"];
// Jobs every run has.
const EVERY_RUN = ["select", "security", "ci-complete"];
// A PR may have run these or not: main never does, so its result does not rest on them.
const BROWSER_FLAGS = ["browser", "prod_build", "part", "sweep"];
// The one matrix that is made at run time: `select` chooses its groups.
const DYNAMIC = { "e2e-part": "${{ fromJSON(needs.select.outputs.part_shards) }}" };

const isMapping = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
const isScalar = (v) => ["string", "number", "boolean"].includes(typeof v);

/** The names a job that ran is listed under, or null when its matrix is made at run time. */
function legNames(id, job) {
  const unknown = (why) => new Error(`ci.yml job ${id}: ${why}`);
  if (!isMapping(job)) throw unknown("not a mapping");
  if (job.name !== undefined) throw unknown("has a name:");
  if (job.uses !== undefined) throw unknown("calls a reusable workflow");
  const matrix = job.strategy?.matrix;
  if (matrix === undefined) return [id];
  if (!isMapping(matrix)) throw unknown("matrix is not a mapping");
  const keys = Object.keys(matrix);
  if (keys.length !== 1 || keys[0] === "include" || keys[0] === "exclude")
    throw unknown(`unknown matrix shape (${keys.join(", ")})`);
  const values = matrix[keys[0]];
  if (Object.hasOwn(DYNAMIC, id) && values === DYNAMIC[id]) return null;
  if (!Array.isArray(values) || values.length === 0 || !values.every(isScalar))
    throw unknown("matrix values are not a plain list");
  return values.map((v) => `${id} (${v})`);
}

/** Map of job id to its listed names (null: made at run time), main-only jobs left out. */
export function workflowJobs(ciYaml) {
  const jobs = load(ciYaml)?.jobs;
  if (!isMapping(jobs) || Object.keys(jobs).length === 0) throw new Error("ci.yml has no jobs");
  return new Map(
    Object.entries(jobs)
      .filter(([id]) => !MAIN_ONLY_JOBS.includes(id))
      .map(([id, job]) => {
        if (!EVERY_RUN.includes(id) && !Object.hasOwn(JOB_FLAG, id))
          throw new Error(`ci.yml job ${id} belongs to no selection output`);
        return [id, legNames(id, job)];
      }),
  );
}

/**
 * Why the run's job list does not fit the selection, or null. A job the selection asks for has every leg successful; one
 * it leaves out is listed once, `skipped`, under its bare id. A browser job may be either, unless `browserAsSelected`
 * (the release check).
 */
export function jobListProblem(ciYaml, selection, listed, { browserAsSelected = false } = {}) {
  const found = new Map();
  for (const job of listed) {
    if (found.has(job.name)) return `job ${job.name} is listed twice`;
    found.set(job.name, job);
  }
  const wrong = (name, want) => {
    const job = found.get(name);
    found.delete(name);
    if (!job) return `missing job ${name}`;
    if (job.status !== "completed" || job.conclusion !== want)
      return `job ${name} is ${job.conclusion ?? job.status}, not ${want}`;
    return null;
  };
  for (const name of MAIN_ONLY_JOBS) {
    const problem = found.has(name) ? wrong(name, "skipped") : null;
    if (problem) return problem;
  }
  for (const [id, legs] of workflowJobs(ciYaml)) {
    const flag = JOB_FLAG[id];
    const either = !browserAsSelected && BROWSER_FLAGS.includes(flag);
    // A browser job that did not run is listed under its bare id as skipped.
    const ran = either ? found.get(id)?.conclusion !== "skipped" : !flag || selection[flag];
    const want = ran ? "success" : "skipped";
    const dynamic = () => [...found.keys()].filter((n) => new RegExp(`^${id} \\(\\d+\\)$`).test(n));
    let names = [id];
    if (want === "success") names = legs ?? dynamic();
    if (names.length === 0) return `missing job ${id}`;
    for (const name of names) {
      const problem = wrong(name, want);
      if (problem) return problem;
    }
  }
  const [extra] = found.keys();
  return extra === undefined ? null : `unexpected job ${extra}`;
}
