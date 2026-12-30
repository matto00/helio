import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { load } from "js-yaml";
import { workflowJobs } from "../ci-main-reuse/workflow.mjs";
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

const selectStep = (ci) => stepWith(ci, "select", "ci-select.mjs select");
const SELECT = /select step differs/;

// [title, mutate(ci, action), problem it must raise]
const MUTATIONS = [
  [
    "a reusable job drops needs: reuse",
    (ci) => (ci.jobs.frontend.needs = ["select"]),
    /frontend: does not need reuse/,
  ],
  ["a job drops needs: select", (ci) => delete ci.jobs.e2e.needs, /e2e: does not need select/],
  ["a browser job waits for reuse", (ci) => (ci.jobs.e2e.needs = ["select", "reuse"]), /must not/],
  ["a condition changes", (ci) => (ci.jobs.frontend.if = "always()"), /frontend: wrong/],
  [
    "backend drops the compile result",
    (ci) => (ci.jobs.backend.if = ci.jobs["docker-image"].if),
    /backend: wrong/,
  ],
  ["a job under another output", (ci) => (ci.jobs.e2e.if = ci.jobs["e2e-part"].if), /e2e: wrong/],
  ["security waits for select", (ci) => (ci.jobs.security.needs = "select"), /security: must run/],
  ["select can be skipped", (ci) => (ci.jobs.select.if = "false"), /select: must run/],
  ["select is forgiven", (ci) => (ci.jobs.select["continue-on-error"] = true), /forgiven/],
  ...["hygiene", "docs-checks", "backend", "e2e", "e2e-part", "e2e-sweep", "e2e-prod-build"].map(
    (id) => [
      `a failure of ${id} is forgiven`,
      (ci) => (ci.jobs[id]["continue-on-error"] = true),
      new RegExp(`${id}: job-level continue-on-error`),
    ],
  ),
  [
    "docs-checks loses a check",
    (ci) =>
      (ci.jobs["docs-checks"].steps = ci.jobs["docs-checks"].steps.filter(
        (s) => s.run !== "npm run check:no-credential-leak",
      )),
    /docs-checks: does not run "npm run check:no-credential-leak"/,
  ],
  ["an output is hardwired", (ci) => (ci.jobs.select.outputs.backend = "false"), /outputs are not/],
  ["an output is dropped", (ci) => delete ci.jobs.select.outputs.part_files, /outputs are not/],
  ["select without depth 2", (ci) => delete ci.jobs.select.steps[0].with, /needs depth 2/],
  ["select with a fixed branch", (ci) => (selectStep(ci).env.CI_HEAD_REF = "bug/x/HEL-1"), SELECT],
  ["select || true", (ci) => (selectStep(ci).run += " || true"), SELECT],
  [
    "e2e-part gets its own steps",
    (ci) => (ci.jobs["e2e-part"].steps = [...ci.jobs.e2e.steps, { run: "x" }]),
    /e2e-part: steps differ/,
  ],
  [
    "e2e-part gets its own env",
    (ci) => (ci.jobs["e2e-part"].env = { ...ci.jobs.e2e.env, X: "1" }),
    /e2e-part: env differ/,
  ],
  [
    "e2e-part runs a fixed matrix",
    (ci) => (ci.jobs["e2e-part"].strategy.matrix.shard = [1]),
    /groups are not select's/,
  ],
  [
    "the shard step is not given the files",
    (ci) => delete stepWith(ci, "e2e", "e2e-shard.mjs run").env,
    /not given the part's files/,
  ],
  [
    "a docs check that hygiene lacks",
    withStep("docs-checks", { run: "npm run only-in-docs" }),
    /only-in-docs" is not a hygiene step/,
  ],
  [
    "hygiene loses a check docs-checks has",
    (ci) =>
      (ci.jobs.hygiene.steps = ci.jobs.hygiene.steps.filter(
        (s) => s.run !== "npm run format:check",
      )),
    /format:check" is not a hygiene step/,
  ],
  [
    "the area check is dropped",
    (ci) =>
      (ci.jobs.frontend.steps = ci.jobs.frontend.steps.filter((s) => !/e2e-areas/.test(s.run))),
    /check:e2e-areas is not run/,
  ],
  [
    "another job saves a browser cache",
    withStep("e2e-sweep", { uses: "./x", with: { "save-apt-cache": "true" } }),
    /e2e-sweep: only main-caches/,
  ],
  ["main-caches waits", (ci) => (ci.jobs["main-caches"].needs = "reuse"), /must not wait/],
  [
    "main-caches only under reuse",
    (ci) => (ci.jobs["main-caches"].if = "needs.reuse.outputs.reuse == 'true'"),
    /main-caches: wrong condition/,
  ],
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

  test("job names: the real ci.yml parses, the part's matrix included", () => {
    const now = workflowJobs(CI);
    assert.ok(now.has("ci-complete") && now.has("frontend"));
    assert.ok(!now.has("reuse") && !now.has("main-caches"));
    assert.equal(now.get("e2e-part"), null);
    assert.ok(now.get("e2e").includes("e2e (17)") && now.get("backend").includes("backend (5)"));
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
      assert.throws(() => workflowJobs(JSON.stringify({ jobs: { hygiene: job } })), /job hygiene/);
    }
    assert.throws(() => workflowJobs(JSON.stringify({ jobs: { lint: {} } })), /no selection/);
  });
}
