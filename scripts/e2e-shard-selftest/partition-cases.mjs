// Pure partition, weight-table and selection cases (moved verbatim from e2e-shard.selftest.mjs).
import { spawnSync } from "node:child_process";
import { join } from "node:path";
import assert from "node:assert/strict";

import {
  partition,
  resolveWeights,
  parseWeights,
  verifyExactlyOnce,
  verifySelection,
  fileArg,
  escapeRegExp,
  exitCodeOf,
  fileSumsForRun,
  weightsFromRuns,
  filesFromList,
} from "../e2e-shard.mjs";
import { here, test, throwsNaming } from "./harness.mjs";

const files = ["a.spec.ts", "b.spec.ts", "c.spec.ts", "d.spec.ts", "e.spec.ts"];
const table = parseWeights(
  "# c\na.spec.ts\t100\nb.spec.ts\t40\nc.spec.ts\t30\nd.spec.ts\t30\nstale.spec.ts\t999\n",
);

test("LPT is deterministic and balanced", () => {
  const { weights } = resolveWeights(files, table);
  const one = partition(files, weights, 2);
  const two = partition([...files].reverse(), weights, 2);
  assert.deepEqual(one, two);
  // order a(100) b(40) e(40, defaulted) c(30) d(30): a->0, b->1, e->1(40<100), c->1(80<100), d->0(100<110)
  assert.deepEqual(one[0].files, ["a.spec.ts", "d.spec.ts"]);
  assert.equal(one[0].load, 130);
  assert.deepEqual(one[1].files, ["b.spec.ts", "c.spec.ts", "e.spec.ts"]);
  assert.equal(one[1].load, 110);
  verifyExactlyOnce(files, one);
});

test("unknown file defaults to the 75th percentile of rows for discovered files; stale rows ignored", () => {
  const { weights, defaulted, stale } = resolveWeights(files, table);
  assert.equal(weights.get("e.spec.ts"), 40); // of 30,30,40,100 -- stale 999 excluded
  assert.deepEqual(defaulted, ["e.spec.ts"]);
  assert.deepEqual(stale, ["stale.spec.ts"]);
});

test("the default is the nearest-rank 75th percentile: index ceil(0.75 x n) - 1; no rows gives 0", () => {
  const fallbackFor = (...secs) => {
    const rows = new Map(secs.map((s, i) => [`k${i}`, s]));
    return resolveWeights([...rows.keys(), "new"], rows).weights.get("new");
  };
  assert.equal(fallbackFor(7), 7);
  assert.equal(fallbackFor(5, 1, 4, 2, 3), 4);
  assert.equal(fallbackFor(8, 7, 6, 5, 4, 3, 2, 1), 6);
  assert.equal(fallbackFor(), 0);
});

test("equal weights tie-break by path then lowest leg index", () => {
  const w = new Map(files.map((f) => [f, 10]));
  const legs = partition(files, w, 2);
  assert.deepEqual(legs[0].files, ["a.spec.ts", "c.spec.ts", "e.spec.ts"]);
  assert.deepEqual(legs[1].files, ["b.spec.ts", "d.spec.ts"]);
});

test("exact partition passes", () => {
  verifyExactlyOnce(files, partition(files, resolveWeights(files, table).weights, 4));
});

test("RED mutation: a partition that drops a file is rejected, naming it", () => {
  const legs = partition(files, resolveWeights(files, table).weights, 3);
  legs[0].files = legs[0].files.filter((f) => f !== "a.spec.ts"); // mutate: drop a.spec.ts
  throwsNaming(() => verifyExactlyOnce(files, legs), "a.spec.ts");
});

test("RED mutation: a duplicated or undiscovered file is rejected, naming it", () => {
  const legs = partition(files, resolveWeights(files, table).weights, 3);
  legs[1].files.push("a.spec.ts");
  throwsNaming(() => verifyExactlyOnce(files, legs), "duplicated=[a.spec.ts]");
  const legs2 = partition(files, resolveWeights(files, table).weights, 3);
  legs2[0].files.push("ghost.spec.ts");
  throwsNaming(() => verifyExactlyOnce(files, legs2), "not-discovered=[ghost.spec.ts]");
});

test("selection must equal assignment, both directions named", () => {
  verifySelection(["a.spec.ts"], ["a.spec.ts"]);
  throwsNaming(() => verifySelection(["a.spec.ts"], ["a.spec.ts", "b.spec.ts"]), "b.spec.ts");
  throwsNaming(() => verifySelection(["a.spec.ts", "c.spec.ts"], ["a.spec.ts"]), "c.spec.ts");
});

test("file arg is anchored, escaped, in /re/ form without g", () => {
  assert.equal(escapeRegExp("a.b-c.spec.ts"), "a\\.b\\-c\\.spec\\.ts");
  const arg = fileArg("hel1-x.spec.ts");
  const re = new RegExp(arg.slice(1, -1));
  assert.ok(arg.startsWith("/") && arg.endsWith("/"));
  assert.ok(re.test("/repo/e2e/hel1-x.spec.ts"));
  assert.ok(!re.test("/repo/e2e/xhel1-x.spec.ts"));
  assert.ok(!re.test("/repo/e2e/hel1-x.spec.ts.bak"));
  assert.ok(!re.test("/repo/e2e/hel1-xyspec.ts")); // dot is literal
});

test("out-of-range leg index: CLI refuses with usage and never reaches Playwright", () => {
  const r = spawnSync("node", [join(here, "e2e-shard.mjs"), "run", "5", "4"], { encoding: "utf8" });
  assert.notEqual(r.status, 0);
  assert.match(r.stderr, /usage: run <index 1\.\.count>/);
});

test("signal-killed child maps to non-zero", () => {
  assert.equal(exitCodeOf(0, null), 0);
  assert.equal(exitCodeOf(3, null), 3);
  assert.notEqual(exitCodeOf(null, "SIGKILL"), 0);
  assert.notEqual(exitCodeOf(null, null), 0);
});

test("a file split across two shard reports of one run is weighted by its SUM; median across runs", () => {
  const rep = (file, ms) => ({
    suites: [{ file, specs: [{ tests: [{ results: [{ duration: ms }] }] }], suites: [] }],
  });
  const run = (a, b) => fileSumsForRun([rep("x.spec.ts", a), rep("x.spec.ts", b)]);
  assert.equal(run(30000, 40000).get("x.spec.ts"), 70000);
  const w = weightsFromRuns([run(30000, 40000), run(10000, 10000), run(35000, 40000)]);
  assert.equal(w.get("x.spec.ts"), 70); // runs 70 / 20 / 75 -> median 70
});

test("filesFromList dedupes and surfaces listing errors", () => {
  assert.deepEqual(filesFromList({ suites: [{ file: "b" }, { file: "a" }, { file: "a" }] }), [
    "a",
    "b",
  ]);
  assert.throws(() => filesFromList({ suites: [], errors: [{ message: "boom" }] }), /boom/);
});
