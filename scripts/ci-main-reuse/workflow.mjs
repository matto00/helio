// Reads ci.yml for the job names a complete run must list, as GitHub displays them. A shape this parser does not know
// throws, which the decision treats as doubt.
import { load } from "js-yaml";

// Jobs that exist for pushes to main only: a PR run lists them as `skipped`, or not at all if it is older than them.
export const MAIN_ONLY_JOBS = ["reuse", "main-caches"];

const isMapping = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
const isScalar = (v) => ["string", "number", "boolean"].includes(typeof v);

function jobNames(id, job) {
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
  if (!Array.isArray(values) || values.length === 0 || !values.every(isScalar))
    throw unknown("matrix values are not a plain list");
  return values.map((v) => `${id} (${v})`);
}

export function expectedJobNames(ciYaml) {
  const jobs = load(ciYaml)?.jobs;
  if (!isMapping(jobs) || Object.keys(jobs).length === 0) throw new Error("ci.yml has no jobs");
  return Object.entries(jobs)
    .filter(([id]) => !MAIN_ONLY_JOBS.includes(id))
    .flatMap(([id, job]) => jobNames(id, job));
}
