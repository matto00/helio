import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { load } from "js-yaml";
import { expectedJobNames } from "../ci-main-reuse/workflow.mjs";
import { structureProblems, PROBE_STEP } from "./structure.mjs";
import { test } from "./harness.mjs";

const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), "utf8");
const CI = read(".github/workflows/ci.yml");
const ACTION = read(".github/actions/e2e-setup/action.yml");

const withStep = (id, step) => (ci) => ci.jobs[id].steps.push(step);
const actionStep = (action, name) => action.runs.steps.find((s) => s.name === name);
const stepWith = (ci, id, text) => ci.jobs[id].steps.find((s) => s.run?.includes(text));
const verdictStep = (ci) => stepWith(ci, "ci-complete", "ci-main-reuse.mjs verdict");
const decideEnv = (ci) => stepWith(ci, "reuse", "ci-main-reuse.mjs decide").env;
const VERDICT = /verdict step differs/;
const DECIDE = /decide step differs/;
const WIRING_MUTATIONS = [
  ["verdict continue-on-error", (ci) => (verdictStep(ci)["continue-on-error"] = true), VERDICT],
  ["verdict with an if:", (ci) => (verdictStep(ci).if = "github.event_name == 'push'"), VERDICT],
  ["verdict || true", (ci) => (verdictStep(ci).run += " || true"), VERDICT],
  ["verdict with a second command", (ci) => (verdictStep(ci).run += "\ntrue"), VERDICT],
  ["verdict without needs", (ci) => delete verdictStep(ci).env.NEEDS_JSON, VERDICT],
  ["verdict with a fixed event", (ci) => (verdictStep(ci).env.CI_EVENT_NAME = "push"), VERDICT],
  ["ci-complete can be skipped", (ci) => delete ci.jobs["ci-complete"].if, /skipped or forgiven/],
  ["a hardwired reuse output", (ci) => (ci.jobs.reuse.outputs.reuse = "true"), /outputs are not/],
  ["the run id output dropped", (ci) => delete ci.jobs.reuse.outputs.run_id, /outputs are not/],
  ["the off switch dropped", (ci) => delete decideEnv(ci).HELIO_CI_REUSE, DECIDE],
  ["a hardwired run attempt", (ci) => (decideEnv(ci).CI_RUN_ATTEMPT = "1"), DECIDE],
  ["before set to the pushed sha", (ci) => (decideEnv(ci).CI_BEFORE = "${{ github.sha }}"), DECIDE],
  ["a hardwired forced flag", (ci) => (decideEnv(ci).CI_FORCED = "false"), DECIDE],
  [
    "a reuse step without a timeout",
    (ci) => delete ci.jobs.reuse.steps[2]["timeout-minutes"],
    /no timeout-minutes/,
  ],
  [
    "the job timeout within the steps' sum",
    (ci) => (ci.jobs.reuse["timeout-minutes"] = 7),
    /not above the steps' sum/,
  ],
];

// [title, mutate(ci, action), problem it must raise]
const MUTATIONS = [
  ["a gated job drops needs: reuse", (ci) => delete ci.jobs.e2e.needs, /e2e: does not need reuse/],
  ["a gated condition changes", (ci) => (ci.jobs.frontend.if = "always()"), /frontend: wrong/],
  [
    "backend drops the compile result",
    (ci) => (ci.jobs.backend.if = ci.jobs.e2e.if),
    /backend: wrong/,
  ],
  ["security waits for reuse", (ci) => (ci.jobs.security.needs = "reuse"), /security: must run/],
  ["a new job", (ci) => (ci.jobs.extra = { steps: [] }), /jobs differ/],
  ["permissions widen", (ci) => (ci.permissions.actions = "read"), /permissions changed/],
  [
    "a ref condition in a gated job",
    withStep("e2e", { if: "github.ref == 'refs/heads/main'", run: "x" }),
    /e2e: step "x" depends/,
  ],
  [
    "a ref in with:",
    withStep("docker-image", {
      uses: "actions/checkout@v7",
      with: { ref: "${{ github.base_ref }}" },
    }),
    /docker-image: step "actions\/checkout" depends/,
  ],
  ["GITHUB_REF in run", withStep("frontend-jest", { run: 'echo "$GITHUB_REF"' }), /frontend-jest/],
  ["GITHUB_BASE_REF", withStep("backend", { run: "git diff $GITHUB_BASE_REF" }), /backend: step/],
  ["GITHUB_HEAD_REF", withStep("e2e", { run: "echo $GITHUB_HEAD_REF" }), /e2e: step/],
  [
    "GITHUB_EVENT_NAME in env",
    withStep("e2e-prod-build", { run: "y", env: { X: "GITHUB_EVENT_NAME" } }),
    /e2e-prod-build: step/,
  ],
  [
    "a second probe-like step without its condition",
    withStep("frontend", { name: PROBE_STEP, run: "echo ${{ github.event_name }}" }),
    /frontend: step/,
  ],
  [
    "a reuse step that can fail",
    (ci) => delete ci.jobs.reuse.steps[0]["continue-on-error"],
    /can fail the job/,
  ],
  [
    "main-caches forgets the apt save",
    (ci) => delete ci.jobs["main-caches"].steps.at(-1).with["save-apt-cache"],
    /save-apt-cache is not true/,
  ],
  ["main-caches on another image", (ci) => (ci.jobs["main-caches"]["runs-on"] = "x"), /runner/],
  [
    "the backend starts under caches-only",
    (ci, a) => delete actionStep(a, "Start backend (sbt run, background)").if,
    /Start backend.*still runs/,
  ],
  [
    "the health wait runs under caches-only",
    (ci, a) => delete actionStep(a, "Wait for backend health").if,
    /Wait for backend health.*still runs/,
  ],
  [
    "a save is off under caches-only",
    (ci, a) => (actionStep(a, "Save apt archive cache").if = "inputs.caches-only != 'true'"),
    /Save apt archive cache.*off/,
  ],
  [
    "the action reads the ref",
    (ci, a) => (actionStep(a, "Install Playwright browsers").run += " $GITHUB_REF"),
    /action: step "Install Playwright browsers" depends/,
  ],
];

export function structureTests() {
  test("real ci.yml and e2e-setup action have the reuse structure", () => {
    assert.deepEqual(structureProblems(load(CI), load(ACTION)), []);
  });

  for (const [title, mutate, problem] of [...MUTATIONS, ...WIRING_MUTATIONS]) {
    test(`structure: ${title} -> found`, () => {
      const ci = load(CI);
      const action = load(ACTION);
      mutate(ci, action);
      assert.match(structureProblems(ci, action).join("; "), problem);
    });
  }

  test("job names: the real ci.yml parses, and larger matrices need no edit", () => {
    const ci = load(CI);
    const now = expectedJobNames(CI);
    assert.ok(now.includes("ci-complete") && now.includes("frontend"));
    assert.ok(!now.includes("reuse") && !now.includes("main-caches"));
    ci.jobs.backend.strategy.matrix.shard = [0, 1, 2, 3, 4, 5];
    ci.jobs.e2e.strategy.matrix.shard = Array.from({ length: 17 }, (_, i) => i + 1);
    const names = expectedJobNames(JSON.stringify(ci));
    assert.equal(names.filter((n) => n.startsWith("backend (")).length, 6);
    assert.equal(names.filter((n) => n.startsWith("e2e (")).length, 17);
    assert.ok(names.includes("e2e (17)") && names.includes("backend (5)"));
  });

  test("job names: shapes the parser does not know throw", () => {
    for (const job of [
      { name: "x" },
      { uses: "./y" },
      { strategy: { matrix: { a: [1], b: [2] } } },
      { strategy: { matrix: { include: [{ a: 1 }] } } },
      { strategy: { matrix: { a: "${{ fromJSON(x) }}" } } },
      { strategy: { matrix: "${{ x }}" } },
      { strategy: { matrix: { a: [] } } },
    ]) {
      assert.throws(() => expectedJobNames(JSON.stringify({ jobs: { a: job } })), /job a/);
    }
  });
}
