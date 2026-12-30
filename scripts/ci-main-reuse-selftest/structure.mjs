// What the real ci.yml and e2e-setup action must look like for the suite selection (HEL-2334) and the reuse on main
// (HEL-2294) to be safe. Pure: takes the parsed documents.
import { isDeepStrictEqual } from "node:util";
import { JOB_FLAG, REUSABLE_JOBS } from "../ci-select/plan.mjs";
import { KNOWN_JOBS } from "../ci-main-reuse/verdict.mjs";
import { wiringProblems } from "./wiring.mjs";

export const PROBE_STEP = "Probe main result reuse (PR only, report only)";
// Anything that can differ between a PR run and a main run of the same tree.
const EVENT_OR_REF =
  /github\.(event|ref|base_ref|head_ref)|GITHUB_(REF|BASE_REF|HEAD_REF|EVENT_NAME|EVENT_PATH)/;
const BROWSER_JOBS = ["e2e", "e2e-part", "e2e-sweep", "e2e-prod-build"];
const PART_MATRIX = "${{ fromJSON(needs.select.outputs.part_shards) }}";
// What a `docs/` pull request runs after `npm ci`: a check taken out of the job would otherwise not be missed.
const DOCS_CHECKS = [
  "format:check",
  "check:openspec-version",
  "check:openspec",
  "check:spec-structure",
  "check:no-credential-leak",
  "check:test-rules",
].map((name) => `npm run ${name}`);
const ACTION_SAVES = ["Save node_modules cache", "Save apt archive cache"];
const SAVE_INPUTS = ["save-node-modules-cache", "save-apt-cache"];
// Steps of the e2e-setup action that `caches-only` must leave running: what the two saves need.
const CACHE_STEPS = [
  "actions/setup-node",
  "Restore node_modules cache",
  "npm ci",
  "npm --prefix frontend ci",
  "Save node_modules cache",
  "Compute apt archive cache key",
  "Restore apt archive cache",
  "Install Playwright system dependencies",
  "Save apt archive cache",
];

const label = (step) => step.name ?? step.uses?.split("@")[0] ?? step.run;
const needsOf = (job) => [job?.needs ?? []].flat();
const stepFields = (s) => JSON.stringify([s.if, s.run, s.env, s.with, s["working-directory"]]);
const stepsOf = (job) => job?.steps ?? [];
const runsOf = (job) => stepsOf(job).map((s) => s.run ?? "");

/** The one condition a job switched by `select` may have. */
export function expectedIf(id) {
  const parts = ["!cancelled()"];
  if (REUSABLE_JOBS.includes(id)) parts.push("needs.reuse.outputs.reuse != 'true'");
  parts.push(`needs.select.outputs.${JOB_FLAG[id]} == 'true'`);
  if (id === "backend") parts.push("needs.backend-compile.result == 'success'");
  return `\${{ ${parts.join(" && ")} }}`;
}

function selectedJobProblems(jobs, bad) {
  for (const id of Object.keys(JOB_FLAG)) {
    const job = jobs[id] ?? {};
    if (!needsOf(job).includes("select")) bad(`${id}: does not need select`);
    if (REUSABLE_JOBS.includes(id) !== needsOf(job).includes("reuse"))
      bad(`${id}: ${REUSABLE_JOBS.includes(id) ? "does not need" : "must not need"} reuse`);
    if (job.if !== expectedIf(id)) bad(`${id}: wrong condition ${job.if}`);
    if (![...REUSABLE_JOBS, ...BROWSER_JOBS].includes(id)) continue;
    if (EVENT_OR_REF.test(JSON.stringify([job.env, job.defaults, job.container, job.services])))
      bad(`${id}: job-level value depends on the event or ref`);
    for (const step of stepsOf(job)) {
      const probe =
        id === "frontend" &&
        step.name === PROBE_STEP &&
        step.if === "github.event_name == 'pull_request'" &&
        step["continue-on-error"] === true;
      if (!probe && EVENT_OR_REF.test(stepFields(step)))
        bad(`${id}: step "${label(step)}" depends on the event or ref`);
    }
  }
}

function browserProblems(jobs, bad) {
  const whole = jobs.e2e ?? {};
  const part = jobs["e2e-part"] ?? {};
  for (const key of ["services", "env", "steps", "runs-on", "timeout-minutes"]) {
    if (!isDeepStrictEqual(part[key], whole[key])) bad(`e2e-part: ${key} differ from e2e's`);
  }
  if (part.strategy?.matrix?.shard !== PART_MATRIX) bad("e2e-part: its groups are not select's");
  const run = stepsOf(whole).find((s) => (s.run ?? "").includes("e2e-shard.mjs run"));
  if (run?.env?.E2E_PART_FILES !== "${{ needs.select.outputs.part_files }}")
    bad("e2e: the shard step is not given the part's files");
}

function cacheProblems(jobs, bad) {
  const caches = jobs["main-caches"] ?? {};
  if (caches.if !== "github.event_name == 'push'") bad("main-caches: wrong condition");
  if (needsOf(caches).length > 0) bad("main-caches: must not wait for another job");
  if (caches["runs-on"] !== jobs.e2e?.["runs-on"]) bad("main-caches: runner differs from e2e");
  const call = stepsOf(caches).find((s) => s.uses === "./.github/actions/e2e-setup");
  for (const input of ["caches-only", ...SAVE_INPUTS]) {
    if (String(call?.with?.[input]) !== "true") bad(`main-caches: ${input} is not true`);
  }
  for (const [id, job] of Object.entries(jobs)) {
    const saves = stepsOf(job).some((s) => SAVE_INPUTS.some((i) => s.with?.[i] !== undefined));
    if (id !== "main-caches" && saves) bad(`${id}: only main-caches saves the browser caches`);
  }
}

export function structureProblems(ci, action) {
  const problems = [];
  const bad = (msg) => problems.push(msg);
  const jobs = ci.jobs;
  const known = [...KNOWN_JOBS, "ci-complete"].sort();
  const actual = Object.keys(jobs).sort();
  if (actual.join() !== known.join()) bad(`jobs differ from the known ones: ${actual.join()}`);
  if (JSON.stringify(ci.permissions) !== '{"contents":"read"}') bad("workflow permissions changed");
  for (const [id, job] of Object.entries(jobs)) {
    if (job.permissions) bad(`${id}: job permissions`);
    for (const step of stepsOf(job)) {
      const usesScript = /ci-main-reuse\.mjs|ci-select\.mjs/.test(step.run ?? "");
      if (usesScript && step.run.includes("${{")) bad(`${id}: \${{ }} inside run`);
    }
  }
  if (problems.length && (!jobs.reuse || !jobs.select)) return problems;

  selectedJobProblems(jobs, bad);
  browserProblems(jobs, bad);
  cacheProblems(jobs, bad);
  for (const id of ["security", "select"]) {
    const job = jobs[id] ?? {};
    if (needsOf(job).length > 0 || job.if) bad(`${id}: must run on every run`);
  }
  if (jobs.reuse?.if !== "github.event_name == 'push'") bad("reuse: wrong condition");
  for (const step of stepsOf(jobs.reuse)) {
    if (step["continue-on-error"] !== true) bad(`reuse: "${label(step)}" can fail the job`);
  }
  for (const run of runsOf(jobs["docs-checks"]).filter(Boolean)) {
    if (!runsOf(jobs.hygiene).includes(run)) bad(`docs-checks: "${run}" is not a hygiene step`);
  }
  for (const run of DOCS_CHECKS) {
    if (!runsOf(jobs["docs-checks"]).includes(run)) bad(`docs-checks: does not run "${run}"`);
  }
  // A forgiven job counts as `success` in `needs`, so `ci-complete` would be green over a red job. Steps may be.
  for (const [id, job] of Object.entries(jobs)) {
    if (job["continue-on-error"] !== undefined) bad(`${id}: job-level continue-on-error`);
  }
  if (stepsOf(jobs.frontend).filter((s) => s.name === PROBE_STEP).length !== 1)
    bad("frontend: the probe step is missing");
  const runs = (id) => runsOf(jobs[id]).join("\n");
  for (const name of ["selftest:ci-main-reuse", "selftest:ci-select"]) {
    if (!runsOf(jobs.hygiene).includes(`npm run ${name}`)) bad(`hygiene: ${name} is not run`);
  }
  if (!runsOf(jobs.frontend).includes("npm run check:e2e-areas"))
    bad("frontend: check:e2e-areas is not run");
  if (!runs("ci-complete").includes("scripts/ci-main-reuse.mjs verdict"))
    bad("ci-complete: the verdict is not run");
  for (const id of actual.filter((j) => j !== "ci-complete")) {
    if (!needsOf(jobs["ci-complete"]).includes(id)) bad(`ci-complete: does not need ${id}`);
  }
  return [...problems, ...wiringProblems(jobs), ...actionProblems(action)];
}

function actionProblems(action) {
  const problems = [];
  if (action.inputs?.["caches-only"]?.default !== "false")
    problems.push("action: caches-only input must default to false");
  for (const step of action.runs.steps) {
    const name = label(step);
    const off = String(step.if ?? "").includes("inputs.caches-only != 'true'");
    const forCaches = CACHE_STEPS.includes(name) || CACHE_STEPS.includes(step.run);
    if (forCaches && off) problems.push(`action: "${name}" is off under caches-only`);
    if (!forCaches && !off) problems.push(`action: "${name}" still runs under caches-only`);
    if (!ACTION_SAVES.includes(name) && EVENT_OR_REF.test(stepFields(step)))
      problems.push(`action: step "${name}" depends on the event or ref`);
  }
  return problems;
}
