// Run-report validation and leg-count cases.
import { spawnSync } from "node:child_process";
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import assert from "node:assert/strict";
import { dump, load } from "js-yaml";

import { defaultE2eLegs, parseWeightsArgs, validateRunReports } from "../e2e-shard.mjs";
import { here, test, throwsNaming } from "./harness.mjs";

const CI_YML = join(here, "..", ".github", "workflows", "ci.yml");
const e2eStrategy = (path) => load(readFileSync(path, "utf8")).jobs.e2e.strategy;
const LEGS = e2eStrategy(CI_YML).matrix.shard.length;

const rep = (shard, stats = { unexpected: 0, flaky: 0 }) => ({ shard, doc: { stats, suites: [] } });
const reps = (k) => Array.from({ length: k }, (_, i) => rep(String(i + 1)));
const full = () => reps(LEGS);
const four = () => reps(4);

test("weights guard: a full set of clean reports passes by default", () =>
  validateRunReports("runX", full()));

test("RED: a runDir without exactly the default leg count of reports is refused, naming the runDir", () => {
  const n = LEGS;
  throwsNaming(() => validateRunReports("runX", full().slice(0, n - 1)), "runX", `found ${n - 1}`);
  throwsNaming(
    () => validateRunReports("runX", [...full(), rep(String(n + 1))]),
    "runX",
    `found ${n + 1}`,
  );
  throwsNaming(
    () => validateRunReports("runX", four()),
    "runX",
    `expected exactly ${n}`,
    "found 4",
  );
});

test("--legs 4 accepts a pre-HEL-1698 four-report run and still refuses 5-of-6 (explicit --legs 6)", () => {
  validateRunReports("runOld", four(), parseWeightsArgs(["--legs", "4", "d"]).legs);
  throwsNaming(() => validateRunReports("runX", reps(6).slice(0, 5), 6), "runX", "found 5");
  assert.deepEqual(parseWeightsArgs(["a", "--legs", "4", "b"]), { legs: 4, runDirs: ["a", "b"] });
  assert.equal(parseWeightsArgs(["a"]).legs, LEGS);
  assert.throws(() => parseWeightsArgs(["--legs", "0", "a"]), /usage/);
  assert.throws(() => parseWeightsArgs(["--legs"]), /usage/);
});

test("CLI: weights --legs 4 accepts four clean reports; without --legs the dir is refused, naming it", () => {
  const dir = mkdtempSync(join(tmpdir(), "e2e-shard-weights-"));
  try {
    const run = join(dir, "run4");
    for (let i = 1; i <= 4; i++) {
      mkdirSync(join(run, `playwright-json-shard-${i}`), { recursive: true });
      writeFileSync(
        join(run, `playwright-json-shard-${i}`, "results.json"),
        JSON.stringify({ stats: { unexpected: 0, flaky: 0 }, suites: [] }),
      );
    }
    const cli = (...args) =>
      spawnSync("node", [join(here, "e2e-shard.mjs"), "weights", ...args], { encoding: "utf8" });
    assert.equal(cli("--legs", "4", run).status, 0);
    const r = cli(run);
    assert.equal(r.status, 1);
    assert.ok(r.stderr.includes(run) && r.stderr.includes(`expected exactly ${LEGS}`), r.stderr);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

/** The one place a second literal remains: `max-parallel` must match the matrix list. */
function checkMaxParallel(path) {
  const strategy = e2eStrategy(path);
  assert.equal(
    strategy["max-parallel"],
    defaultE2eLegs(path),
    `e2e max-parallel is ${strategy["max-parallel"]} but the e2e matrix lists ${defaultE2eLegs(path)} legs`,
  );
}

/** Runs `fn` on a copy of ci.yml whose e2e strategy was changed by `mutate`. */
function withMutatedCi(mutate, fn) {
  const dir = mkdtempSync(join(tmpdir(), "e2e-shard-ci-"));
  try {
    const doc = load(readFileSync(CI_YML, "utf8"));
    mutate(doc.jobs.e2e.strategy);
    const path = join(dir, "ci.yml");
    writeFileSync(path, dump(doc));
    fn(path);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test("the default leg count is the ci.yml e2e matrix length, and max-parallel equals it", () => {
  assert.equal(defaultE2eLegs(), LEGS);
  checkMaxParallel(CI_YML);
});

test("RED mutation: a matrix list that max-parallel does not follow fails, naming both", () => {
  withMutatedCi(
    (strategy) => strategy.matrix.shard.push(LEGS + 1),
    (path) => {
      assert.equal(defaultE2eLegs(path), LEGS + 1);
      throwsNaming(
        () => checkMaxParallel(path),
        `max-parallel is ${LEGS} `,
        `lists ${LEGS + 1} legs`,
      );
    },
  );
});

test("RED mutation: a missing or empty matrix list throws, naming the file", () => {
  for (const mutate of [(s) => delete s.matrix.shard, (s) => (s.matrix.shard = [])]) {
    withMutatedCi(mutate, (path) => throwsNaming(() => defaultE2eLegs(path), path, "matrix.shard"));
  }
});

test("RED: missing stats, unexpected > 0 and flaky > 0 are refused, naming runDir and shard", () => {
  const noStats = full();
  noStats[2] = { shard: "3", doc: { suites: [] } };
  throwsNaming(() => validateRunReports("runY", noStats), "runY", "shard 3", "missing stats");
  const bad = full();
  bad[1] = rep("2", { unexpected: 2, flaky: 0 });
  throwsNaming(() => validateRunReports("runY", bad), "runY", "shard 2", "unexpected=2");
  const flaky = full();
  flaky[3] = rep("4", { unexpected: 0, flaky: 1 });
  throwsNaming(() => validateRunReports("runY", flaky), "runY", "shard 4", "flaky=1");
});
