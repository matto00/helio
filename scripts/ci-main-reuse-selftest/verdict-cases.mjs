import assert from "node:assert/strict";
import { verdict } from "../ci-main-reuse/verdict.mjs";
import { test } from "./harness.mjs";

const GATED = ["frontend", "frontend-jest", "backend", "e2e", "e2e-prod-build", "docker-image"];
const main = { eventName: "push", ref: "refs/heads/main", repository: "matto00/helio" };
const pull = { eventName: "pull_request", ref: "refs/pull/1/merge", repository: "matto00/helio" };

function needs({ reused }) {
  const out = {};
  for (const id of GATED) out[id] = { result: reused ? "skipped" : "success", outputs: {} };
  out.security = { result: "success", outputs: {} };
  out["backend-compile"] = { result: "success", outputs: {} };
  out.reuse = {
    result: "success",
    outputs: reused ? { reuse: "true", pr: "1595", run_id: "52128448128" } : { reuse: "false" },
  };
  out["main-caches"] = { result: reused ? "success" : "skipped", outputs: {} };
  return out;
}

const prRun = () => {
  const n = needs({ reused: false });
  n.reuse = { result: "skipped", outputs: {} };
  return n;
};

const RED = [
  ["skipped test job without reuse", false, (n) => (n.frontend.result = "skipped"), /frontend/],
  ["kept job skipped without reuse", false, (n) => (n.security.result = "skipped"), /security/],
  ["main-caches ran without reuse", false, (n) => (n["main-caches"].result = "success"), /main-/],
  ["reuse job failed", false, (n) => (n.reuse.result = "failure"), /reuse is failure/],
  ["a test job ran although reused", true, (n) => (n.e2e.result = "success"), /e2e is success/],
  ["a kept job failed under reuse", true, (n) => (n.security.result = "failure"), /security/],
  ["main-caches skipped under reuse", true, (n) => (n["main-caches"].result = "skipped"), /main-/],
  ["an unknown job", true, (n) => (n.lint = { result: "success" }), /unknown job lint/],
  ["a missing job", true, (n) => delete n.e2e, /missing job e2e/],
  ["reuse without a PR number", true, (n) => delete n.reuse.outputs.pr, /without a numeric/],
  ["reuse without a run id", true, (n) => (n.reuse.outputs.run_id = ""), /without a numeric/],
  ["a run id that is not a number", true, (n) => (n.reuse.outputs.run_id = "1/x"), /numeric/],
];

export function verdictTests() {
  test("verdict: a full main run is green", () => {
    const v = verdict({ ...main, needs: needs({ reused: false }) });
    assert.equal(v.ok, true, v.problems.join("; "));
    assert.equal(v.reused, false);
  });

  test("verdict: a PR run (reuse and main-caches skipped) is green", () => {
    const v = verdict({ ...pull, needs: prRun() });
    assert.equal(v.ok, true, v.problems.join("; "));
  });

  test("verdict: a reused main run is green and links the PR run", () => {
    const v = verdict({ ...main, needs: needs({ reused: true }) });
    assert.equal(v.ok, true, v.problems.join("; "));
    assert.match(
      v.summary,
      /PR #1595.*https:\/\/github\.com\/matto00\/helio\/actions\/runs\/52128448128/,
    );
  });

  test("verdict: reuse claimed off a main push is red", () => {
    for (const where of [pull, { ...main, ref: "refs/heads/x" }]) {
      const v = verdict({ ...where, needs: needs({ reused: true }) });
      assert.equal(v.ok, false);
      assert.match(v.problems.join("; "), /not a push to main/);
    }
  });

  for (const [title, reused, mutate, problem] of RED) {
    test(`verdict: ${title} -> red`, () => {
      const n = needs({ reused });
      mutate(n);
      const v = verdict({ ...main, needs: n });
      assert.equal(v.ok, false);
      assert.match(v.problems.join("; "), problem);
    });
  }
}
