// The wiring the rules rest on: what reaches the decision and the verdict, and that neither step can be skipped, forgiven
// or cut off by the job timeout. Values are compared whole, so a removed or hardwired line is found.
import { isDeepStrictEqual } from "node:util";
import { FLAGS } from "../ci-select/plan.mjs";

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

const SELECT_STEP = {
  id: "select",
  run: "node scripts/ci-select.mjs select",
  env: {
    GH_TOKEN: expr("github.token"),
    CI_EVENT_NAME: expr("github.event_name"),
    CI_HEAD_REF: expr("github.head_ref"),
    CI_PR_NUMBER: expr("github.event.pull_request.number"),
    CI_REPOSITORY: expr("github.repository"),
  },
};

const SELECT_OUTPUTS = Object.fromEntries(
  ["kind", ...FLAGS, "part_shards", "part_files"].map((name) => [
    name,
    expr(`steps.select.outputs.${name}`),
  ]),
);

function selectProblems(job) {
  const problems = [];
  if (!isDeepStrictEqual(job?.outputs, SELECT_OUTPUTS))
    problems.push("select: outputs are not the select step's outputs");
  if (!isDeepStrictEqual(stepRunning(job, "ci-select.mjs select"), SELECT_STEP))
    problems.push("select: the select step differs from the expected one");
  const checkout = job?.steps?.find((s) => String(s.uses).startsWith("actions/checkout@"));
  if (checkout?.with?.["fetch-depth"] !== 2) problems.push("select: the checkout needs depth 2");
  if (job?.["continue-on-error"] !== undefined) problems.push("select: a failure is forgiven");
  return problems;
}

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
  const problems = [...timeoutProblems(jobs.reuse), ...selectProblems(jobs.select)];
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
