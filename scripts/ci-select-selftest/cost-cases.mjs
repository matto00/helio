// The sums of scripts/ci-pr-cost.mjs (D15).
import assert from "node:assert/strict";
import { runCost, summarize } from "../ci-pr-cost.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";

const job = (name, minutes, conclusion = "success") => ({
  name,
  conclusion,
  started_at: "2026-12-30T10:00:00Z",
  completed_at: new Date(Date.parse("2026-12-30T10:00:00Z") + minutes * 60000).toISOString(),
});

export function costTests() {
  test("cost: skipped jobs are no check and cost nothing", () => {
    const jobs = [job("e2e (1)", 10), job("security", 2), job("backend", 5, "skipped")];
    assert.deepEqual(runCost(jobs), { checks: 2, minutes: 12, browser: 10 });
  });
  test("cost: medians per kind of branch, then over all runs", () => {
    const run = (branch, minutes) => ({ branch, checks: 3, minutes, browser: 0 });
    const rows = summarize([
      run("task/frontend/a/HEL-1", 10),
      run("task/frontend/a/HEL-1", 30),
      run("task/frontned/b/HEL-2", 5),
    ]);
    assert.deepEqual(
      rows.map((r) => [r.kind, r.prs, r.runs, r.minutes]),
      [
        ["bad name", 1, 1, 5],
        ["frontend", 1, 2, 20],
        ["all", 2, 3, 10],
      ],
    );
  });
}
