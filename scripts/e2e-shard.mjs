#!/usr/bin/env node
// HEL-1361 -- weighted e2e shard assignment for the CI `e2e` matrix.
//
//   node scripts/e2e-shard.mjs run <index> <count>      CI: run leg <index> (1-based) of <count>
//   node scripts/e2e-shard.mjs plan [<count>]           print every leg's assignment (no tests run; default: ci.yml's e2e matrix)
//   node scripts/e2e-shard.mjs weights [--legs <n>] [--list <list.json>] <runDir>...   regenerate e2e/shard-weights.tsv on stdout
//
// Why: Playwright 1.55's `--shard` cuts the alphabetically ordered test groups by test COUNT, so
// one slow file (state-surface-contrast-guard) landed wholly on one leg. This script partitions the
// spec FILES by weight (longest-processing-time-first, mirroring backend/project/TestShards.scala).
//
// HEL-2334: with E2E_PART_FILES set (a JSON list; the `e2e-part` job) `run` and `plan` shard only those of its files
// that Playwright discovers, and fail when it discovers none.
//
// Discovery is still Playwright's own (HEL-951): `playwright test --list` honours the config's
// `testDir` glob and `testIgnore`. The weight table only orders/weighs files; it never adds one.
// Every leg recomputes ALL legs, verifies the partition is exact, and re-lists the exact selection
// it is about to run, failing (naming files) on any difference. An empty leg never runs the suite.
//
// Regenerate the table from CI Playwright JSON artifacts (never a local run, never hand-edited).
// Each <runDir> holds ONE CI run's per-shard reports, i.e. <runDir>/<shard>/results.json, e.g.
//   for r in <runId>...; do gh run download "$r" -p 'playwright-json-shard-*' -D /tmp/art/$r; done
//   (artifacts land as <runDir>/playwright-json-shard-<n>/results.json -- both layouts work)
//   node scripts/e2e-shard.mjs weights /tmp/art/<runId>... > e2e/shard-weights.tsv
// When specs were split or moved since those runs, give the CURRENT test list so each result is weighted to the file that
// now holds the test (by title path; HEL-1778), instead of to the file the old report names:
//   npx playwright test --list --reporter=json --project=dev > /tmp/list.json
//   node scripts/e2e-shard.mjs weights --list /tmp/list.json /tmp/art/<runId>... > e2e/shard-weights.tsv
import { fileURLToPath } from "node:url";

import { SHARD_PROJECT_ARG, plan, printPlan, run, weightsMode } from "./e2e-shard/commands.mjs";
import { partFromEnv } from "./e2e-shard/partition.mjs";
import { defaultE2eLegs } from "./e2e-shard/reports.mjs";

// The selftest and any importer keep the entry's original export surface.
export {
  attributeFile,
  currentTests,
  fileSumsForRun,
  weightsFromRuns,
} from "./e2e-shard/attribute.mjs";
export {
  choosePart,
  partFromEnv,
  escapeRegExp,
  exitCodeOf,
  fileArg,
  filesFromList,
  median,
  parseWeights,
  partition,
  resolveWeights,
  verifyExactlyOnce,
  verifySelection,
} from "./e2e-shard/partition.mjs";
export { defaultE2eLegs, parseWeightsArgs, validateRunReports } from "./e2e-shard/reports.mjs";
export { SHARD_PROJECT_ARG };

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const [mode, ...rest] = process.argv.slice(2);
  try {
    if (mode === "run") await run(Number(rest[0]), Number(rest[1]));
    else if (mode === "plan") {
      const n = Number(rest[0] ?? defaultE2eLegs());
      if (!Number.isInteger(n) || n < 1) throw new Error("usage: plan <count >= 1>");
      printPlan(plan(n, partFromEnv(process.env)));
    } else if (mode === "weights") weightsMode(rest);
    else
      throw new Error(
        "usage: e2e-shard.mjs run <index> <count> | plan [<count>] | weights [--legs <n>] [--list <list.json>] <runDir>...",
      );
  } catch (e) {
    console.error(`e2e-shard: ${e.message}`);
    process.exit(1);
  }
}
