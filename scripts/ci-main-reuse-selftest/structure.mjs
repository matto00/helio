// What the real ci.yml and e2e-setup action must look like for reuse to be safe. Pure: takes the parsed documents.
import { GATED_JOBS, KEPT_JOBS } from "../ci-main-reuse/verdict.mjs";
import { wiringProblems } from "./wiring.mjs";

const GATED_IF = "${{ !cancelled() && needs.reuse.outputs.reuse != 'true' }}";
const BACKEND_IF =
  "${{ !cancelled() && needs.reuse.outputs.reuse != 'true' && needs.backend-compile.result == 'success' }}";
export const PROBE_STEP = "Probe main result reuse (PR only, report only)";
// Anything that can differ between a PR run and a main run of the same tree.
const EVENT_OR_REF =
  /github\.(event|ref|base_ref|head_ref)|GITHUB_(REF|BASE_REF|HEAD_REF|EVENT_NAME|EVENT_PATH)/;
const ACTION_SAVES = ["Save node_modules cache", "Save apt archive cache"];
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
const needsOf = (job) => [job.needs ?? []].flat();
const stepFields = (s) => JSON.stringify([s.if, s.run, s.env, s.with, s["working-directory"]]);

export function structureProblems(ci, action) {
  const problems = [];
  const bad = (msg) => problems.push(msg);
  const jobs = ci.jobs;
  const known = [...GATED_JOBS, ...KEPT_JOBS, "ci-complete"].sort();
  const actual = Object.keys(jobs).sort();
  if (actual.join() !== known.join()) bad(`jobs differ from gated+kept: ${actual.join()}`);
  if (JSON.stringify(ci.permissions) !== '{"contents":"read"}') bad("workflow permissions changed");
  for (const [id, job] of Object.entries(jobs)) {
    if (job.permissions) bad(`${id}: job permissions`);
    for (const step of job.steps ?? []) {
      const usesScript = /ci-main-reuse\.mjs/.test(step.run ?? "");
      if (usesScript && step.run.includes("${{")) bad(`${id}: \${{ }} inside run`);
    }
  }
  if (problems.length && !jobs.reuse) return problems;

  for (const id of GATED_JOBS) {
    const job = jobs[id] ?? {};
    if (!needsOf(job).includes("reuse")) bad(`${id}: does not need reuse`);
    const want = id === "backend" ? BACKEND_IF : GATED_IF;
    if (job.if !== want) bad(`${id}: wrong condition ${job.if}`);
    if (EVENT_OR_REF.test(JSON.stringify([job.env, job.defaults, job.container, job.services])))
      bad(`${id}: job-level value depends on the event or ref`);
    for (const step of job.steps ?? []) {
      const probe =
        id === "frontend" &&
        step.name === PROBE_STEP &&
        step.if === "github.event_name == 'pull_request'" &&
        step["continue-on-error"] === true;
      if (!probe && EVENT_OR_REF.test(stepFields(step)))
        bad(`${id}: step "${label(step)}" depends on the event or ref`);
    }
  }
  for (const id of ["security", "backend-compile"]) {
    const job = jobs[id] ?? {};
    if (needsOf(job).includes("reuse") || job.if) bad(`${id}: must run whatever reuse answers`);
  }
  if (jobs.reuse?.if !== "github.event_name == 'push'") bad("reuse: wrong condition");
  for (const step of jobs.reuse?.steps ?? []) {
    if (step["continue-on-error"] !== true) bad(`reuse: "${label(step)}" can fail the job`);
  }
  const caches = jobs["main-caches"] ?? {};
  if (caches.if !== "needs.reuse.outputs.reuse == 'true'") bad("main-caches: wrong condition");
  if (!needsOf(caches).includes("reuse")) bad("main-caches: does not need reuse");
  if (caches["runs-on"] !== jobs.e2e?.["runs-on"]) bad("main-caches: runner differs from e2e");
  const call = (caches.steps ?? []).find((s) => s.uses === "./.github/actions/e2e-setup");
  for (const input of ["caches-only", "save-node-modules-cache", "save-apt-cache"]) {
    if (String(call?.with?.[input]) !== "true") bad(`main-caches: ${input} is not true`);
  }
  const probes = (jobs.frontend?.steps ?? []).filter((s) => s.name === PROBE_STEP);
  if (probes.length !== 1) bad("frontend: the probe step is missing");
  const runs = (id) => (jobs[id]?.steps ?? []).map((s) => s.run ?? "").join("\n");
  if (!runs("frontend").includes("npm run selftest:ci-main-reuse"))
    bad("frontend: the selftest is not run");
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
