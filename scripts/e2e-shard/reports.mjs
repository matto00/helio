// CI report validation and `weights` argument parsing (moved verbatim from e2e-shard.mjs).
import { existsSync, readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

// The `e2e` matrix leg count in .github/workflows/ci.yml (HEL-1698 owner ruling: 6; HEL-1772 owner ruling: 7; HEL-1793 owner ruling: 8; HEL-2087 owner ruling: 12; HEL-2093 owner ruling: 14). The selftest asserts this equals
// that matrix's length, so the two cannot drift. `weights` expects this many reports per run unless `--legs <n>` says
// the run predates a leg-count change (weights are per-file sums across all reports, so they do not depend on n).
export const DEFAULT_E2E_LEGS = 14;
export const EXPECTED_SHARD_REPORTS = DEFAULT_E2E_LEGS;

/** Throws naming runDir and shard unless the run holds exactly `expected` clean reports. */
export function validateRunReports(runDir, reports, expected = EXPECTED_SHARD_REPORTS) {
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

export function findReports(runDir, expected = EXPECTED_SHARD_REPORTS) {
  const out = [];
  for (const d of readdirSync(runDir, { withFileTypes: true })) {
    const p = join(runDir, d.name, "results.json");
    if (d.isDirectory() && existsSync(p))
      out.push({ shard: d.name, doc: JSON.parse(readFileSync(p, "utf8")) });
  }
  validateRunReports(runDir, out, expected);
  return out.map((r) => r.doc);
}

/** `--legs <n>` and `--list <file>` (any position) -> { legs, runDirs[, list] }; legs defaults to EXPECTED_SHARD_REPORTS. */
export function parseWeightsArgs(args) {
  const runDirs = [];
  let legs = EXPECTED_SHARD_REPORTS;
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
  return list === undefined ? { legs, runDirs } : { legs, runDirs, list };
}
