// The workflow's structure: where the key is, who can reach it, what the jobs depend on.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync, readdirSync } from "node:fs";
import yaml from "js-yaml";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { FIXED, JOB_FLAG } from "../ci-select/plan.mjs";
import { at, load } from "./subject.mjs";

const SECRET = "LINEAR_CI_API_KEY";
const TEST_JOBS = ["sweep", "e2e", "e2e-prod-build"];
const source = () => readFileSync(at(".github/workflows/e2e-slow.yml"), "utf8");
const workflow = () => yaml.load(source());
const steps = (job) => job.steps ?? [];
const keyed = () =>
  Object.entries(workflow().jobs).filter(([, j]) => JSON.stringify(j).includes(SECRET));

export function structureTests() {
  test("structure: the secret is named in one job and one step's env only", () => {
    assert.deepEqual(
      keyed().map(([id]) => id),
      ["tickets"],
    );
    const job = workflow().jobs.tickets;
    const withKey = steps(job).filter((s) => JSON.stringify(s).includes(SECRET));
    assert.equal(withKey.length, 1);
    assert.equal(withKey[0].env.LINEAR_CI_API_KEY, "${{ secrets.LINEAR_CI_API_KEY }}");
    assert.equal(source().split(`secrets.${SECRET}`).length, 2);
    assert.ok(!JSON.stringify(workflow().env ?? {}).includes("secrets."));
    for (const file of readdirSync(at(".github/workflows"))) {
      if (file === "e2e-slow.yml") continue;
      assert.ok(!readFileSync(at(`.github/workflows/${file}`), "utf8").includes(SECRET), file);
    }
  });
  test("structure: the key job runs only on main, from the schedule or a manual start", () => {
    const condition = workflow().jobs.tickets.if.replace(/\s+/g, " ");
    assert.equal(
      condition,
      "!cancelled() && github.ref == 'refs/heads/main' && (github.event_name == 'schedule' || github.event_name == 'workflow_dispatch')",
    );
  });
  test("structure: no pull_request_target, permissions are exactly contents: read", () => {
    assert.ok(!source().includes("pull_request_target"));
    assert.deepEqual(workflow().permissions, { contents: "read" });
    for (const [id, job] of Object.entries(workflow().jobs))
      assert.equal(job.permissions, undefined, id);
  });
  test("structure: the key job checks out scripts/nightly only and runs nothing else", () => {
    const job = workflow().jobs.tickets;
    const checkout = steps(job).find((s) => s.uses?.startsWith("actions/checkout@"));
    assert.equal(checkout.with["sparse-checkout"].trim(), "scripts/nightly");
    assert.equal(checkout.with["sparse-checkout-cone-mode"], false);
    assert.equal(checkout.with["persist-credentials"], false);
    for (const step of steps(job)) {
      if (step.uses) assert.match(step.uses, /^actions\/(checkout|download-artifact|setup-node)@/);
      else assert.equal(step.run, "node scripts/nightly/tickets.mjs");
    }
    assert.ok(!JSON.stringify(job).includes("e2e/"));
  });
  test("structure: a missing result file does not stop the key job", () => {
    const download = steps(workflow().jobs.tickets).find((s) =>
      s.uses?.startsWith("actions/download-artifact@"),
    );
    assert.equal(download["continue-on-error"], true);
  });
  test("structure: no expression inside a run block holds an untrusted value", () => {
    const trusted = /^(matrix\.shard|strategy\.job-total)$/;
    for (const [id, job] of Object.entries(workflow().jobs))
      for (const step of steps(job))
        for (const [, inner] of (step.run ?? "").matchAll(/\$\{\{\s*(.*?)\s*\}\}/g))
          assert.match(inner, trusted, `${id}: ${inner}`);
  });
  test("structure: the result job has the name results.mjs reads, and is red unless every leg passed", async () => {
    const { RESULT_JOB, WORKFLOW_FILE } = await load("scripts/nightly/results.mjs");
    assert.equal(WORKFLOW_FILE, "e2e-slow.yml");
    const job = workflow().jobs[RESULT_JOB];
    assert.ok(job, RESULT_JOB);
    assert.equal(job.name, undefined);
    assert.deepEqual([job.needs].flat(), ["decide", ...TEST_JOBS]);
    assert.equal(job.if, workflow().jobs.sweep.if);
    assert.deepEqual(steps(job)[0].env, {
      SWEEP: "${{ needs.sweep.result }}",
      E2E: "${{ needs.e2e.result }}",
      PROD_BUILD: "${{ needs.e2e-prod-build.result }}",
    });
  });
  // HEL-2334 D11: the night row of the suite table. The step's own script is run with each job's result.
  test("structure: the night is green only when the sweeps, the suite and the prod-build tests are", () => {
    const script = steps(workflow().jobs["nightly-result"])[0].run;
    const night = (results) =>
      spawnSync("bash", ["-ec", script], {
        env: { PATH: process.env.PATH, ...results },
      }).status;
    const green = { SWEEP: "success", E2E: "success", PROD_BUILD: "success" };
    assert.equal(night(green), 0);
    for (const name of Object.keys(green))
      for (const result of ["failure", "cancelled", "skipped", ""])
        assert.notEqual(night({ ...green, [name]: result }), 0, `${name}=${result}`);
  });
  // A forgiven job counts as `success` for the jobs that need it, so a red leg would pass as a green night.
  test("structure: no job forgives its own failure", () => {
    for (const [id, job] of Object.entries(workflow().jobs))
      assert.equal(job["continue-on-error"], undefined, id);
  });
  test("structure: a night runs those test jobs and no other", () => {
    const jobs = workflow().jobs;
    assert.deepEqual(Object.keys(jobs).sort(), [
      ...["decide", "gather", "nightly-result", "tickets", ...TEST_JOBS].sort(),
    ]);
    for (const id of TEST_JOBS) {
      assert.equal(jobs[id].needs, "decide", id);
      assert.equal(jobs[id].if, jobs.sweep.if, id);
    }
    assert.deepEqual(
      jobs.e2e.strategy.matrix.shard,
      Array.from({ length: 17 }, (_, i) => i + 1),
    );
  });
  // HEL-2334 D10: an `rc/` pull request covers every test behind the nightly result.
  test("structure: every job behind nightly-result has a ci.yml job with the same steps that rc runs", () => {
    const ci = yaml.load(readFileSync(at(".github/workflows/ci.yml"), "utf8")).jobs;
    const night = workflow().jobs;
    // `ci.yml` alone passes the chosen part's files to the shared step; `rc` leaves them empty.
    const testSteps = (job) =>
      steps(job).map((step) => {
        if (step.env?.E2E_PART_FILES === undefined) return step;
        const { env, ...rest } = step;
        const others = Object.entries(env).filter(([key]) => key !== "E2E_PART_FILES");
        return others.length ? { ...rest, env: Object.fromEntries(others) } : rest;
      });
    const behind = [night["nightly-result"].needs].flat().filter((id) => id !== "decide");
    assert.ok(behind.length >= 3);
    for (const id of behind) {
      const ciId = id === "sweep" ? "e2e-sweep" : id;
      assert.equal(FIXED.rc[JOB_FLAG[ciId]], true, `rc does not select ${ciId}`);
      assert.deepEqual(testSteps(ci[ciId]), testSteps(night[id]), id);
      for (const key of ["runs-on", "services", "env", "timeout-minutes"])
        assert.deepEqual(ci[ciId][key], night[id][key], `${id}: ${key}`);
      assert.deepEqual(ci[ciId].strategy?.matrix, night[id].strategy?.matrix, `${id}: matrix`);
    }
    // A test job left out of nightly-result would not count.
    const tests = Object.entries(night).filter(([, j]) =>
      steps(j).some((s) => s.uses === "./.github/actions/e2e-setup"),
    );
    assert.deepEqual(tests.map(([id]) => id).sort(), [...behind].sort());
  });
  test("structure: a failed decide runs the tests, and the legs are named sweep (n)", () => {
    const sweep = workflow().jobs.sweep;
    assert.equal(sweep.if, "!cancelled() && needs.decide.outputs.run != 'false'");
    assert.equal(sweep.strategy["fail-fast"], false);
    assert.deepEqual(Object.keys(sweep.strategy.matrix), ["shard"]);
    assert.equal(sweep.name, undefined);
    assert.equal(sweep["timeout-minutes"], 30);
    const command = steps(sweep).find((s) => s.run?.includes("playwright test"));
    assert.equal(
      command.run,
      "npx playwright test --grep @nightly --shard=${{ matrix.shard }}/${{ strategy.job-total }}",
    );
    assert.equal(command.env.HELIO_E2E_SLOW, "1");
    assert.ok(steps(sweep).some((s) => s.run?.includes("check-e2e-slow-results.mjs")));
  });
  test("structure: gather reads red first, flaky even when that fails, and always uploads", () => {
    const gather = workflow().jobs.gather;
    assert.deepEqual([gather.needs].flat(), ["nightly-result"]);
    assert.equal(gather.if, "!cancelled()");
    assert.equal(gather["timeout-minutes"], 20);
    const runs = steps(gather).filter((s) => s.run);
    assert.deepEqual(
      runs.map((s) => s.run),
      ["node scripts/nightly/gather.mjs red", "node scripts/nightly/gather.mjs flaky"],
    );
    assert.equal(runs[1].if, "!cancelled()");
    const upload = steps(gather).find((s) => s.uses?.startsWith("actions/upload-artifact@"));
    assert.equal(upload.if, "always()");
    const jobs = workflow().jobs;
    assert.deepEqual([jobs.tickets.needs].flat(), ["nightly-result", "gather"]);
  });
  test("structure: gather's job limit is above the sum of both budgets", async () => {
    const { BUDGET_MS } = await load("scripts/nightly/gather.mjs");
    // The counting step took 245 s on GitHub (run 52526080763).
    assert.equal(BUDGET_MS.flaky, 600000);
    const limit = workflow().jobs.gather["timeout-minutes"] * 60000;
    assert.ok(limit > BUDGET_MS.red + BUDGET_MS.flaky, `${limit} ms`);
  });
  test("structure: nightly schedules, manual start, the pull request filter, no push", () => {
    const on = workflow().on;
    assert.deepEqual(
      on.schedule.map((s) => s.cron),
      ["37 3 * * *", "37 7 * * *"],
    );
    assert.ok("workflow_dispatch" in on);
    assert.ok(on.pull_request.paths.includes(".github/workflows/e2e-slow.yml"));
    assert.ok(!("push" in on));
    assert.equal(workflow().concurrency["cancel-in-progress"], false);
  });
}
