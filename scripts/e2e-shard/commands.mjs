// The run / plan / weights commands (moved verbatim from e2e-shard.mjs). WEIGHTS_PATH is recomputed
// one directory deeper so it resolves to the same absolute e2e/shard-weights.tsv.
import { spawn, spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { basename, join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

import { currentTests, fileSumsForRun, weightsFromRuns } from "./attribute.mjs";
import {
  choosePart,
  exitCodeOf,
  fileArg,
  filesFromList,
  parseWeights,
  partFromEnv,
  partition,
  resolveWeights,
  verifyExactlyOnce,
  verifySelection,
} from "./partition.mjs";
import { findReports, parseWeightsArgs } from "./reports.mjs";

const WEIGHTS_PATH = join(
  dirname(fileURLToPath(import.meta.url)),
  "..",
  "..",
  "e2e",
  "shard-weights.tsv",
);

// HEL-1691: the shard legs run the `dev` project only; `@prod-build` tests belong to the dedicated `e2e-prod-build` job.
export const SHARD_PROJECT_ARG = "--project=dev";

function playwrightJson(args) {
  const r = spawnSync(
    "npx",
    ["playwright", "test", "--list", "--reporter=json", SHARD_PROJECT_ARG, ...args],
    {
      encoding: "utf8",
      maxBuffer: 256 * 1024 * 1024,
    },
  );
  if (r.status !== 0) throw new Error(`playwright --list failed (exit ${r.status}): ${r.stderr}`);
  return JSON.parse(r.stdout);
}

export function plan(count, part = null) {
  const discovered = filesFromList(playwrightJson([]));
  if (discovered.length === 0) throw new Error("playwright discovered no spec files");
  const { files, undiscovered } = choosePart(discovered, part);
  if (undiscovered.length)
    console.log(`not discovered by Playwright, not run: ${undiscovered.join(", ")}`);
  // Weights (and their default) come from the whole suite, whatever part runs.
  const { weights, defaulted, stale } = resolveWeights(
    discovered,
    parseWeights(readFileSync(WEIGHTS_PATH, "utf8")),
  );
  const legs = partition(files, weights, count);
  verifyExactlyOnce(files, legs);
  return { files, legs, weights, defaulted: defaulted.filter((f) => files.includes(f)), stale };
}

export function printPlan({ legs, weights, defaulted, stale }, only) {
  legs.forEach((l, i) => {
    if (only !== undefined && only !== i) return;
    console.log(
      `leg ${i + 1}/${legs.length}: ${l.files.length} files, ${l.load.toFixed(0)}s weighted`,
    );
    for (const f of l.files)
      console.log(
        `  ${weights.get(f).toFixed(0).padStart(4)}s  ${f}${defaulted.includes(f) ? "  (defaulted)" : ""}`,
      );
  });
  if (defaulted.length) console.log(`defaulted (no weight row): ${defaulted.join(", ")}`);
  if (stale.length) console.log(`stale weight rows (not discovered, ignored): ${stale.join(", ")}`);
}

export async function run(index, count) {
  if (
    !Number.isInteger(index) ||
    !Number.isInteger(count) ||
    count < 1 ||
    index < 1 ||
    index > count
  ) {
    throw new Error(`usage: run <index 1..count> <count>; got ${index}/${count}`);
  }
  const p = plan(count, partFromEnv(process.env));
  printPlan(p, index - 1);
  const mine = p.legs[index - 1].files;
  if (mine.length === 0)
    throw new Error(`leg ${index}/${count} has no assigned specs; refusing to run the full suite`);
  const args = mine.map(fileArg);
  verifySelection(mine, filesFromList(playwrightJson(args)));
  const code = await new Promise((resolve) => {
    const child = spawn("npx", ["playwright", "test", SHARD_PROJECT_ARG, ...args], {
      stdio: "inherit",
    });
    child.on("error", () => resolve(1));
    child.on("close", (c, s) => resolve(exitCodeOf(c, s)));
  });
  process.exit(code);
}

const WEIGHTS_USAGE = "usage: weights [--legs <n>] [--list <list.json>] <runDir>...";

export function weightsMode(args) {
  const { legs, runDirs, list } = parseWeightsArgs(args);
  if (runDirs.length === 0) throw new Error(WEIGHTS_USAGE);
  const current = list ? currentTests(JSON.parse(readFileSync(list, "utf8"))) : undefined;
  const diag = { reattributed: [], dropped: [] };
  const w = weightsFromRuns(
    runDirs.map((d) => {
      try {
        return fileSumsForRun(findReports(d, legs), current, diag);
      } catch (e) {
        throw new Error(`${basename(d)}: ${e.message}`);
      }
    }),
  );
  if (current) reportAttribution(diag);
  console.log(
    "# HEL-1361 e2e shard weights: seconds per spec file, from CI Playwright JSON reports.",
  );
  console.log("# Per run: durations summed across ALL shard reports; weight = median across runs.");
  console.log(`# Runs: ${runDirs.map((d) => basename(d)).join(" ")}`);
  console.log(
    list
      ? "# Regenerate: node scripts/e2e-shard.mjs weights --list <list.json> <runDir>... > e2e/shard-weights.tsv (<list.json> = npx playwright test --list --reporter=json --project=dev; never hand-edit)."
      : "# Regenerate: node scripts/e2e-shard.mjs weights <runDir>... > e2e/shard-weights.tsv (never hand-edit).",
  );
  for (const f of [...w.keys()].sort()) console.log(`${f}\t${w.get(f)}`);
}

/** stderr: every distinct test whose result moved to another file, and every dropped result (HEL-1778). */
function reportAttribution({ reattributed, dropped }) {
  const group = (rows, key) => {
    const m = new Map();
    for (const r of rows) m.set(key(r), (m.get(key(r)) ?? 0) + 1);
    return [...m].sort();
  };
  const moved = group(reattributed, (r) => `${r.titlePath}\t${r.from} -> ${r.to}`);
  if (reattributed.length)
    console.error(
      `e2e-shard: re-attributed ${reattributed.length} result(s) of ${moved.length} test(s) away from the file the report names:`,
    );
  for (const [k, count] of moved) {
    const [title, move] = k.split("\t");
    console.error(`  re-attributed: ${title}  (${move}, ${count} result(s))`);
  }
  const gone = group(dropped, (r) => `${r.titlePath}\t${r.file}`);
  if (dropped.length)
    console.error(
      `e2e-shard: dropped ${dropped.length} result(s) of ${gone.length} test(s) whose file is no longer discovered and that match no current test:`,
    );
  for (const [k, count] of gone) {
    const [title, file] = k.split("\t");
    console.error(`  dropped: ${title}  (${file}, ${count} result(s))`);
  }
}
