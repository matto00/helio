// The wiring the rules rest on: what reaches the decision and the verdict, and that neither step can be skipped, forgiven
// or cut off by the job timeout. Values are compared whole, so a removed or hardwired line is found.
import { isDeepStrictEqual } from "node:util";

const expr = (value) => "${{ " + value + " }}";

const DECIDE_STEP = {
  id: "decide",
  "continue-on-error": true,
  run: "node scripts/ci-main-reuse.mjs decide",
  env: {
    HELIO_CI_REUSE: expr("vars.HELIO_CI_REUSE || 'on'"),
    GH_TOKEN: expr("github.token"),
    CI_EVENT_NAME: expr("github.event_name"),
    CI_REF: expr("github.ref"),
    CI_FORCED: expr("github.event.forced"),
    CI_RUN_ATTEMPT: expr("github.run_attempt"),
    CI_BEFORE: expr("github.event.before"),
    CI_SHA: expr("github.sha"),
    CI_REPOSITORY: expr("github.repository"),
  },
};

const VERDICT_STEP = {
  run: "node scripts/ci-main-reuse.mjs verdict",
  env: {
    NEEDS_JSON: expr("toJSON(needs)"),
    CI_EVENT_NAME: expr("github.event_name"),
    CI_REF: expr("github.ref"),
    CI_REPOSITORY: expr("github.repository"),
  },
};

const OUTPUTS = Object.fromEntries(
  ["reuse", "pr", "run_id"].map((name) => [name, expr(`steps.decide.outputs.${name}`)]),
);

// The one step of `job` whose command names `command`, without its name and timeout.
function stepRunning(job, command) {
  const found = (job?.steps ?? []).filter((s) => String(s.run ?? "").includes(command));
  if (found.length !== 1) return null;
  const rest = { ...found[0] };
  delete rest.name;
  delete rest["timeout-minutes"];
  return rest;
}

// A step that stalls must fail on its own bound: a job that runs into its timeout is `cancelled`, which turns
// ci-complete red although every test ran.
function timeoutProblems(reuse) {
  const limits = (reuse?.steps ?? []).map((s) => s["timeout-minutes"]);
  if (!limits.every((n) => Number.isInteger(n) && n > 0))
    return ["reuse: a step has no timeout-minutes"];
  const sum = limits.reduce((a, b) => a + b, 0);
  return reuse["timeout-minutes"] > sum
    ? []
    : [`reuse: job timeout ${reuse["timeout-minutes"]} is not above the steps' sum ${sum}`];
}

export function wiringProblems(jobs) {
  const problems = timeoutProblems(jobs.reuse);
  if (!isDeepStrictEqual(jobs.reuse?.outputs, OUTPUTS))
    problems.push("reuse: outputs are not the decide step's outputs");
  if (!isDeepStrictEqual(stepRunning(jobs.reuse, "ci-main-reuse.mjs decide"), DECIDE_STEP))
    problems.push("reuse: the decide step differs from the expected one");
  const gate = jobs["ci-complete"];
  if (gate?.if !== "always()" || gate["continue-on-error"] !== undefined)
    problems.push("ci-complete: the job can be skipped or forgiven");
  if (!isDeepStrictEqual(stepRunning(gate, "ci-main-reuse.mjs verdict"), VERDICT_STEP))
    problems.push("ci-complete: the verdict step differs from the expected one");
  return problems;
}
