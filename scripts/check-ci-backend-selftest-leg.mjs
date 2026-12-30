#!/usr/bin/env node
// HEL-1936 / HEL-2298 static guard over two pieces of ci.yml's backend wiring:
// - the sbt hang-diagnostics selftest must not be able to drop out of CI unnoticed: its step sits in a job that also
//   runs when `main` reuses a PR's result (KEPT_JOBS, no job condition but the backend suite's selection, HEL-2334,
//   which is always on for a push), and only an explicit "not needed" answer of
//   scripts/ci-sbt-selftest-needed.mjs skips it;
// - (HEL-2267) the backend job's `max-parallel`, when present, equals the number of matrix legs.
// Runs in the CI `hygiene` job next to the other ci-sbt guards (CI-only, no hook).
import { readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { load } from "js-yaml";
import { KEPT_JOBS } from "./ci-main-reuse/verdict.mjs";

export const STEP_NAME = "Selftest sbt hang diagnostics";
export const DECIDE_ID = "sbt-selftest";
export const STEP_IF = `steps.${DECIDE_ID}.outputs.run != 'false'`;
// The only condition the selftest's job may have.
export const JOB_IF = "${{ !cancelled() && needs.select.outputs.backend == 'true' }}";
const STEP_RUN = "time npm run selftest:ci-sbt";
const DECIDE_RUN = "node scripts/ci-sbt-selftest-needed.mjs";

// Returns a list of problem strings (empty = ok).
export function checkText(text) {
  let jobs;
  try {
    jobs = load(text)?.jobs;
  } catch (e) {
    return [`the workflow is not parseable YAML: ${String(e.message).split("\n")[0]}`];
  }
  if (!jobs?.backend) return ["no `backend:` job found in the workflow"];
  return [...selftestProblems(jobs), ...maxParallelProblems(jobs.backend)];
}

// HEL-2267: `max-parallel` below the leg count would make legs wait for each other. Absent means unthrottled.
function maxParallelProblems(job) {
  const legs = job.strategy?.matrix?.shard;
  if (!Array.isArray(legs) || legs.length === 0 || legs.some((n) => !Number.isInteger(n)))
    return ["the backend job has no `shard: [..]` matrix list of integers"];
  const max = job.strategy["max-parallel"];
  if (max === undefined || max === legs.length) return [];
  return [
    `the backend job \`max-parallel\` is ${max} but the matrix has ${legs.length} legs (shard: [${legs.join(", ")}])`,
  ];
}

function selftestProblems(jobs) {
  const found = Object.entries(jobs).flatMap(([id, job]) =>
    (job.steps ?? []).map((step, at) => ({ id, job, step, at })).filter((s) => isSelftest(s.step)),
  );
  if (found.length !== 1)
    return [`expected one \`${STEP_NAME}\` step running the selftest, found ${found.length}`];
  const { id, job, step, at } = found[0];
  const problems = [];
  const bad = (msg) => problems.push(`${id}: ${msg}`);
  if (!KEPT_JOBS.includes(id))
    bad(`the selftest sits in a job a reused main run skips (not one of ${KEPT_JOBS.join(", ")})`);
  if (job.if !== undefined && job.if !== JOB_IF)
    bad(`the selftest's job has a condition (${job.if})`);
  if (step.name !== STEP_NAME || step.run !== STEP_RUN)
    bad(`the selftest step must be named \`${STEP_NAME}\` and run \`${STEP_RUN}\``);
  if (step.if !== STEP_IF)
    bad(`the selftest step's condition must be \`${STEP_IF}\`, is ${step.if}`);
  if (step["continue-on-error"] !== undefined || job["continue-on-error"] !== undefined)
    bad("a failing selftest must fail the job (no continue-on-error)");
  const before = job.steps.slice(0, at);
  const decide = before.find((s) => s.id === DECIDE_ID);
  if (!decide || decide.run !== DECIDE_RUN || decide.if !== undefined)
    bad(`an unconditional step \`id: ${DECIDE_ID}\` running \`${DECIDE_RUN}\` must come first`);
  const checkout = before.find((s) => String(s.uses).startsWith("actions/checkout@"));
  if (checkout?.with?.["fetch-depth"] !== 2)
    bad("the job's checkout needs `fetch-depth: 2` (the PR merge commit and its first parent)");
  return problems;
}

const isSelftest = (step) =>
  String(step.name).startsWith(STEP_NAME) || /selftest:ci-sbt(?![\w-])/.test(step.run ?? "");

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const root = join(dirname(fileURLToPath(import.meta.url)), "..");
  const file = join(root, ".github", "workflows", "ci.yml");
  const problems = checkText(readFileSync(file, "utf8"));
  if (problems.length) {
    for (const p of problems) process.stderr.write(`check-ci-backend-selftest-leg: ${p}\n`);
    process.exit(1);
  }
  process.stdout.write("check-ci-backend-selftest-leg: ok\n");
}
