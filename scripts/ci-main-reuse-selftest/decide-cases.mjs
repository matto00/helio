import assert from "node:assert/strict";
import { decide, RULES } from "../ci-main-reuse/decide.mjs";
import { BOTH_JOBS, clientFor, jobList, P, RUN_ID, world, job } from "./fixture.mjs";
import { backendOnly, DOUBT_CASES, RULE_CASES } from "./rule-cases.mjs";
import { test } from "./harness.mjs";

export async function answer(mutate, rules = RULES) {
  const w = world();
  mutate?.(w);
  const client = clientFor(w);
  const slept = [];
  const result = await decide(w.input, client, { rules, sleep: async (ms) => slept.push(ms) });
  return { ...result, calls: client.calls, slept };
}

export function ruleCaseTests(rules = RULES) {
  for (const [id, title, mutate, reason] of RULE_CASES) {
    test(`${id}: ${title} -> full`, async () => {
      const r = await answer(mutate, rules);
      assert.equal(r.reuse, false, "answered reuse");
      assert.equal(r.rule, id, r.reason);
      assert.match(r.reason, reason);
    });
  }
}

export function decideTests() {
  test("the passing world answers reuse with the PR and run", async () => {
    const r = await answer();
    assert.equal(r.reuse, true, r.reason);
    assert.equal(r.pr, 1595);
    assert.equal(r.runId, RUN_ID);
  });

  test("a `stack` of null is no stack", async () => {
    const r = await answer((w) => (w.record.stack = null));
    assert.equal(r.reuse, true, r.reason);
  });

  // A stack or a rebase merge pushes several commits at once: `before` is then not the parent of the pushed commit.
  test("a push of several commits is compared with `before`, not with the parent", async () => {
    const r = await answer((w) => (w.commit.parents = [{ sha: "6".repeat(40) }]));
    assert.equal(r.reuse, true, r.reason);
    const compared = r.calls.filter((c) => c.startsWith("compare/"));
    assert.equal(compared.length, 2);
    assert.ok(compared.every((c) => c.startsWith(`compare/${P}...`)));
  });

  test("main-only jobs listed as skipped are accepted", async () => {
    const r = await answer((w) =>
      w.jobs.push(job("reuse", "skipped"), job("main-caches", "skipped")),
    );
    assert.equal(r.reuse, true, r.reason);
  });

  test("a PR list that lags is read again, then accepted", async () => {
    let reads = 0;
    const r = await answer((w) => {
      const real = w.pulls;
      Object.defineProperty(w, "pulls", { get: () => (reads++ < 2 ? [] : real) });
    });
    assert.equal(r.reuse, true, r.reason);
    assert.deepEqual(r.slept, [10000, 10000]);
  });

  test("an empty PR list is given up after 60 s", async () => {
    const r = await answer((w) => (w.pulls = []));
    assert.equal(
      r.slept.reduce((a, b) => a + b, 0),
      60000,
    );
  });

  test("the switch stops before any request", async () => {
    const r = await answer((w) => (w.input.switchValue = "off"));
    assert.deepEqual(r.calls, []);
  });

  test("every rule case is stopped by its own rule only", async () => {
    for (const [id, title, mutate] of RULE_CASES) {
      const r = await answer(
        mutate,
        RULES.filter((rule) => rule.id !== id),
      );
      assert.equal(r.reuse, true, `${id} "${title}" is also stopped elsewhere: ${r.reason}`);
    }
  });

  test("every rule R1-R11 has a case", () => {
    const ids = RULES.map((r) => r.id).sort();
    assert.deepEqual(ids, [...new Set(RULE_CASES.map((c) => c[0]))].sort());
    assert.equal(ids.length, 11);
  });

  test("a partial run on a green previous tip is reused", async () => {
    const r = await answer((w) => backendOnly(w));
    assert.equal(r.reuse, true, r.reason);
  });

  test("a full-test run, every browser leg green, is reused", async () => {
    const r = await answer((w) => {
      const branch = "task/full-test/some-work/HEL-606";
      w.branch = w.pulls[0].head.ref = w.runs[0].head_branch = branch;
      w.jobs = jobList([...BOTH_JOBS, "e2e", "e2e-prod-build"]);
    });
    assert.equal(r.reuse, true, r.reason);
  });

  test("a run with a browser part is reused whatever its groups", async () => {
    const r = await answer((w) => {
      w.jobs = [...w.jobs.filter((j) => j.name !== "e2e-part"), job("e2e-part (1)")];
    });
    assert.equal(r.reuse, true, r.reason);
  });

  for (const [title, mutate, reason] of DOUBT_CASES) {
    test(`doubt: ${title} -> full`, async () => {
      const r = await answer(mutate);
      assert.equal(r.reuse, false, "answered reuse");
      assert.match(r.reason, reason);
    });
  }
}
