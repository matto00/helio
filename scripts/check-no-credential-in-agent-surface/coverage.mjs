// The coverage-drift guard (moved verbatim from the entry).
import { readdirSync } from "node:fs";
import { join, relative } from "node:path";

import { SURFACES, repoRoot } from "./constants.mjs";

// ── Coverage-drift guard (design.md Decision 1/1a/1b) ───────────────────────

// Hardcoded duplicate of the root-matching directory patterns in
// `.gitignore` — see the entry's header comment for the full table and the
// rationale for why this isn't derived at runtime. Exported read-only for the
// self-test's `.gitignore` consistency check (HEL-1369).
export const IGNORED_TOP_LEVEL = new Set([
  "node_modules",
  "dist",
  "build",
  "coverage",
  "playwright-report",
  "test-results",
  "e2e-evidence",
]);

// PARTIAL: a declared surface root is beneath this top-level directory, but
// the rest of the directory is deliberately not scanned. Distinct from
// UNSCANNED so a future loss of the surface root is never indistinguishable
// from a deliberate acknowledgment (design.md Decision 1a).
const PARTIAL_COVERAGE = {
  frontend:
    "only frontend/src/features/assistant/** (the `assistant` surface) is scanned; the rest of " +
    "the frontend tree is not an agent-facing or credential-fixture surface",
  backend:
    "only backend/src/test/resources/** (the `fixture` surface) is scanned; backend application " +
    "source is a code tree where the named-literal shape is common (e.g. test values like " +
    "`re_test_key_should_never_be_logged`) and widening the scan there is a deliberate, tracked " +
    "follow-up, not this ticket's scope (HEL-846 design.md Decision 3)",
};

// UNSCANNED: no declared surface root touches this top-level directory at
// all. Each entry states why that's an acceptable, deliberate gap.
const ACKNOWLEDGED_UNSCANNED = {
  e2e: "Playwright specs against the running app, not a credential-fixture or agent-surface directory",
  infra:
    "deployment scripts read secrets from the environment/Secret Manager; none are committed here",
  schemas: "JSON Schema contract definitions; no credential-shaped values are ever declared there",
  "shared-test-fixtures":
    "client/server parity fixtures (HEL-1071: layout geometry cases); plain data, no credential-shaped values",
  scripts:
    "build/CI tooling scripts; a code tree where the named-literal shape is common and widening " +
    "the scan there is a deliberate, tracked follow-up, not this ticket's scope " +
    "(HEL-846 design.md Decision 3)",
};

/** Classifies every top-level directory name in `topLevelDirNames` into
 *  `covered` / `partial` / `unscanned`, or collects it as `unclassified`.
 *  Exported as a pure function (rather than only run against
 *  `readdirSync(repoRoot)`) so task 2.6/5.5's verification can invoke it
 *  against the MAIN CHECKOUT's directory listing too, without modifying
 *  that checkout or running its own (pre-change) copy of this script —
 *  see design.md Decision 1b. Pure: no filesystem access, no process.exit —
 *  safe to import without triggering a scan (unlike the CLI body below,
 *  which only runs under the `import.meta.url` entry guard). */
export function classifyTopLevelDirs(topLevelDirNames) {
  const result = { covered: [], partial: [], unscanned: [], unclassified: [] };
  for (const name of topLevelDirNames) {
    if (name.startsWith(".")) continue; // dot-directories are out of scope (design.md 1c)
    if (IGNORED_TOP_LEVEL.has(name)) continue;

    const dirPath = join(repoRoot, name);
    const fullyCovered = SURFACES.some((s) => relative(dirPath, s.root) === "");
    const surfaceBeneath = SURFACES.some((s) => {
      const rel = relative(dirPath, s.root);
      // `rel` is the path from `dirPath` to the surface root. It's "beneath"
      // `dirPath` exactly when it's non-empty (not equal — that's the
      // fullyCovered case above) and doesn't start by climbing out (`..`).
      return rel !== "" && !rel.startsWith("..");
    });

    if (fullyCovered) {
      result.covered.push(name);
    } else if (surfaceBeneath) {
      if (Object.prototype.hasOwnProperty.call(PARTIAL_COVERAGE, name)) {
        result.partial.push(name);
      } else {
        result.unclassified.push(name);
      }
    } else if (Object.prototype.hasOwnProperty.call(ACKNOWLEDGED_UNSCANNED, name)) {
      result.unscanned.push(name);
    } else {
      result.unclassified.push(name);
    }
  }
  return result;
}

/** Computes the coverage-drift errors (one per unclassified top-level
 *  directory) without exiting — collected here rather than exiting
 *  immediately so a drift finding and a vacuity finding that are both true
 *  on the same run (e.g. the self-test's helio-mcp-rename case, where the
 *  moved-aside directory is simultaneously an unclassified top-level
 *  directory AND the cause of a zero-file `mcp` surface) are BOTH reported,
 *  instead of the first-computed check silently masking the second
 *  (design.md Decision 5's ordering note). */
export function computeDriftErrors() {
  const topLevelDirNames = readdirSync(repoRoot, { withFileTypes: true })
    .filter((e) => e.isDirectory())
    .map((e) => e.name);
  const { unclassified } = classifyTopLevelDirs(topLevelDirNames);
  return unclassified.map(
    (name) =>
      `COVERAGE DRIFT: top-level directory "${name}" is not classified as covered, ` +
      "partial, or acknowledged-unscanned. Add it to a declared surface's root (SURFACES), " +
      "to PARTIAL_COVERAGE with the scanned subtree and a reason, or to ACKNOWLEDGED_UNSCANNED " +
      "with a one-line reason.",
  );
}
