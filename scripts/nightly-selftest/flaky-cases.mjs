// Counting tests that failed and then passed on a rerun (flaky.mjs).
import assert from "node:assert/strict";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { annotation, job, REPO, run, withGitHub } from "./fake-github.mjs";
import { load } from "./subject.mjs";

const T = { file: "a.spec.ts", title: "group › does the thing on a phone" };
const NOW = new Date("2026-12-28T12:00:00Z");

/** A ci run whose first attempt failed `name` with these tests and whose second attempt passed it. */
function flaked(id, tests = [T], { name = "e2e (3)", first = "failure", ...extra } = {}) {
  const failed = job(id * 10 + 1, name, first);
  const passed = job(id * 10 + 2, name, "success", { started_at: "2026-12-28T09:00:00Z" });
  return {
    run: run(id, [[failed], [passed]], { workflow: "ci.yml", event: "pull_request", ...extra }),
    annotations: tests ? { [failed.id]: [annotation(tests)] } : {},
  };
}

function world(...cases) {
  return {
    runs: cases.map((c) => c.run),
    annotations: Object.assign({}, ...cases.map((c) => c.annotations)),
  };
}

async function count(data) {
  const { findFlaky } = await load("scripts/nightly/flaky.mjs");
  return withGitHub(data, (client) => findFlaky({ client, repository: REPO, now: NOW }));
}

/** `flaked(1)` as the 100th of 101 ci runs, newest first: the last run of the first page. `change` runs before page 2. */
function onThePageBoundary(change) {
  const filler = (i, hour) =>
    run(1000 + i, [[]], { workflow: "ci.yml", created_at: `2026-12-28T${hour}:00:00Z` });
  const target = flaked(1, [T], { created_at: "2026-12-27T00:00:00Z" });
  const newer = Array.from({ length: 99 }, (_, i) => filler(i, "10"));
  const older = run(2000, [[]], { workflow: "ci.yml", created_at: "2026-12-20T00:00:00Z" });
  let changed = false;
  return {
    runs: [...newer, target.run, older],
    annotations: target.annotations,
    before(url, runs) {
      if (changed || !url.pathname.includes("ci.yml") || url.searchParams.get("page") !== "2")
        return;
      changed = true;
      change(runs, filler);
    },
  };
}

export function flakyTests() {
  test("flaky: a run listed twice because a new one pushed the pages counts once", async () => {
    const out = await count(onThePageBoundary((runs, filler) => runs.push(filler(500, "11"))));
    assert.equal(out.findings.length, 0);
    assert.equal(out.once, 1);
  });
  test("flaky: a run skipped because one went away between pages fails", async () => {
    const data = onThePageBoundary((runs) => runs.splice(0, 1));
    await assert.rejects(count(data), /changed while/);
  });
  test("flaky: two runs within 14 days make one finding with both runs", async () => {
    const { findings } = await count(world(flaked(1), flaked(2)));
    assert.equal(findings.length, 1);
    assert.deepEqual([findings[0].file, findings[0].title], [T.file, T.title]);
    assert.deepEqual(findings[0].events.map((e) => e.runId).sort(), [1, 2]);
  });
  test("flaky: one run is not enough", async () => {
    assert.equal((await count(world(flaked(1)))).findings.length, 0);
  });
  test("flaky: a job that never passed on the commit gives no event", async () => {
    const red = (id) => {
      const c = flaked(id);
      c.run.attempts[1][0].conclusion = "failure";
      return c;
    };
    assert.equal((await count(world(red(1), red(2)))).findings.length, 0);
  });
  test("flaky: a test counts once per run however many attempts", async () => {
    const c = flaked(1);
    const again = job(19, "e2e (3)", "failure", { started_at: "2026-12-28T08:00:00Z" });
    c.run.attempts.splice(1, 0, [again]);
    c.run.run_attempt = 3;
    c.annotations[19] = [annotation([T])];
    assert.equal((await count(world(c))).findings.length, 0);
  });
  test("flaky: a fork's run is left out", async () => {
    const fork = flaked(2, [T], { head_repository: { full_name: "someone/helio" } });
    assert.equal((await count(world(flaked(1), fork))).findings.length, 0);
  });
  test("flaky: a run older than 14 days is left out", async () => {
    const old = flaked(2, [T], { created_at: "2026-12-10T00:00:00Z" });
    assert.equal((await count(world(flaked(1), old))).findings.length, 0);
  });
  test("flaky: a job that is not a browser job is left out", async () => {
    const other = (id) => flaked(id, [T], { name: "backend (2)" });
    assert.equal((await count(world(other(1), other(2)))).findings.length, 0);
  });
  test("flaky: the prod-build job and the nightly legs count", async () => {
    const a = flaked(1, [T], { name: "e2e-prod-build" });
    const b = flaked(2, [T], { name: "sweep (2)", workflow: "e2e-slow.yml", event: "schedule" });
    assert.equal((await count(world(a, b))).findings.length, 1);
  });
  for (const name of ["e2e-part (2)", "e2e-sweep (1)", "e2e (17)"]) {
    test(`flaky: the job ${name} counts`, async () => {
      const cases = [1, 2].map((id) => flaked(id, [T], { name }));
      assert.equal((await count(world(...cases))).findings.length, 1);
    });
  }
  test("flaky: a job with more than 8 failed tests is counted and gives no event", async () => {
    const many = Array.from({ length: 9 }, (_, i) => ({ file: "a.spec.ts", title: `case ${i}` }));
    const out = await count(world(flaked(1, many), flaked(2, many)));
    assert.equal(out.findings.length, 0);
    assert.equal(out.broken.length, 2);
  });
  test("flaky: a job that failed without naming a test is counted and gives no event", async () => {
    const stopped = flaked(1, null, { first: "cancelled" });
    const setup = flaked(2, null);
    const out = await count(world(stopped, setup));
    assert.equal(out.findings.length, 0);
    assert.equal(out.unnamed.length, 2);
  });
  test("flaky: an unreadable record fails and says which", async () => {
    const data = { ...world(flaked(1), flaked(2)), broken: /attempts\/1\/jobs/ };
    await assert.rejects(count(data), /attempts\/1\/jobs/);
  });
  test("flaky: a malformed annotation fails and says which job", async () => {
    const c = flaked(1);
    c.annotations[11] = [{ title: "helio-e2e-failed", message: '{"failed":1,"tests":[{"file"' }];
    await assert.rejects(count(world(c)), /job 11/);
  });
  test("flaky: more than 1000 runs cannot be paged and fails", async () => {
    const runs = Array.from({ length: 1001 }, (_, i) => run(i + 1, [[]], { workflow: "ci.yml" }));
    await assert.rejects(count({ runs }), /1000/);
  });
  test("flaky: a run of an unknown shape fails", async () => {
    const c = flaked(1);
    delete c.run.head_sha;
    await assert.rejects(count(world(c)), /unknown shape/);
  });
  test("flaky: findings are ordered by events", async () => {
    const U = { file: "b.spec.ts", title: "another long enough test title" };
    const out = await count(world(flaked(1, [T, U]), flaked(2, [T, U]), flaked(3, [U])));
    assert.deepEqual(
      out.findings.map((f) => f.file),
      ["b.spec.ts", "a.spec.ts"],
    );
  });
}
