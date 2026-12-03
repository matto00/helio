// Run-report validation and `weights` leg-count cases (moved verbatim from e2e-shard.selftest.mjs).
import { spawnSync } from "node:child_process";
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import assert from "node:assert/strict";
import { load } from "js-yaml";

import {
  parseWeightsArgs,
  validateRunReports,
  DEFAULT_E2E_LEGS,
  EXPECTED_SHARD_REPORTS,
} from "../e2e-shard.mjs";
import { here, test, throwsNaming } from "./harness.mjs";

const rep = (shard, stats = { unexpected: 0, flaky: 0 }) => ({ shard, doc: { stats, suites: [] } });
const reps = (k) => Array.from({ length: k }, (_, i) => rep(String(i + 1)));
const full = () => reps(EXPECTED_SHARD_REPORTS);
const four = () => reps(4);

test("weights guard: a full set of clean reports passes by default", () =>
  validateRunReports("runX", full()));

test("RED: a runDir without exactly the default leg count of reports is refused, naming the runDir", () => {
  const n = EXPECTED_SHARD_REPORTS;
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
  assert.equal(parseWeightsArgs(["a"]).legs, EXPECTED_SHARD_REPORTS);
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
    assert.ok(
      r.stderr.includes(run) && r.stderr.includes(`expected exactly ${EXPECTED_SHARD_REPORTS}`),
      r.stderr,
    );
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("default leg count equals the ci.yml e2e matrix length (cannot drift)", () => {
  const ci = load(readFileSync(join(here, "..", ".github", "workflows", "ci.yml"), "utf8"));
  const strategy = ci.jobs.e2e.strategy;
  assert.equal(
    strategy.matrix.shard.length,
    DEFAULT_E2E_LEGS,
    `ci.yml e2e matrix has ${strategy.matrix.shard.length} legs but DEFAULT_E2E_LEGS is ${DEFAULT_E2E_LEGS}`,
  );
  assert.equal(
    strategy["max-parallel"],
    DEFAULT_E2E_LEGS,
    `ci.yml e2e max-parallel is ${strategy["max-parallel"]} but DEFAULT_E2E_LEGS is ${DEFAULT_E2E_LEGS}`,
  );
  assert.equal(
    EXPECTED_SHARD_REPORTS,
    DEFAULT_E2E_LEGS,
    "EXPECTED_SHARD_REPORTS drifted from DEFAULT_E2E_LEGS",
  );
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
