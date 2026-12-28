// CI report validation, the leg count and `weights` argument parsing.
import { existsSync, readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { load } from "js-yaml";

const CI_WORKFLOW = fileURLToPath(new URL("../../.github/workflows/ci.yml", import.meta.url));

/**
 * The e2e leg count: the length of the `e2e` job's matrix list, the only place it is set. `weights` expects this many
 * reports per run unless `--legs <n>` says the run predates a leg-count change (weights are per-file sums across all
 * reports, so they do not depend on n).
 */
export function defaultE2eLegs(workflow = CI_WORKFLOW) {
  const shard = load(readFileSync(workflow, "utf8"))?.jobs?.e2e?.strategy?.matrix?.shard;
  if (!Array.isArray(shard) || shard.length === 0)
    throw new Error(`${workflow}: jobs.e2e.strategy.matrix.shard is missing or empty`);
  return shard.length;
}

/** Throws naming runDir and shard unless the run holds exactly `expected` clean reports. */
export function validateRunReports(runDir, reports, expected = defaultE2eLegs()) {
  if (reports.length !== expected) {
    throw new Error(
      `${runDir}: expected exactly ${expected} shard reports, found ${reports.length} [${reports.map((r) => r.shard)}]`,
    );
  }
  for (const { shard, doc } of reports) {
    const st = doc?.stats;
    if (!st || typeof st.unexpected !== "number" || typeof st.flaky !== "number") {
      throw new Error(`${runDir}: shard ${shard} report has missing stats (unexpected/flaky)`);
    }
    if (st.unexpected > 0)
      throw new Error(`${runDir}: shard ${shard} report has unexpected=${st.unexpected}`);
    if (st.flaky > 0) throw new Error(`${runDir}: shard ${shard} report has flaky=${st.flaky}`);
  }
}

export function findReports(runDir, expected = defaultE2eLegs()) {
  const out = [];
  for (const d of readdirSync(runDir, { withFileTypes: true })) {
    const p = join(runDir, d.name, "results.json");
    if (d.isDirectory() && existsSync(p))
      out.push({ shard: d.name, doc: JSON.parse(readFileSync(p, "utf8")) });
  }
  validateRunReports(runDir, out, expected);
  return out.map((r) => r.doc);
}

/** `--legs <n>` and `--list <file>` (any position) -> { legs, runDirs[, list] }; legs defaults to defaultE2eLegs(). */
export function parseWeightsArgs(args) {
  const runDirs = [];
  let legs;
  let list;
  for (let i = 0; i < args.length; i++) {
    if (args[i] === "--legs") {
      legs = Number(args[++i]);
      if (!Number.isInteger(legs) || legs < 1) throw new Error("usage: --legs <count >= 1>");
    } else if (args[i] === "--list") {
      list = args[++i];
      if (!list)
        throw new Error("usage: --list <list.json from playwright --list --reporter=json>");
    } else runDirs.push(args[i]);
  }
  legs ??= defaultE2eLegs();
  return list === undefined ? { legs, runDirs } : { legs, runDirs, list };
}
