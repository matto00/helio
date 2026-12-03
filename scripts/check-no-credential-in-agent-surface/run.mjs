// The CLI body (moved verbatim from the entry). `mainRan` is module state read by the entry's
// fail-closed backstop through a live binding.
import { relative } from "node:path";

import { assertSurfacesValid, collectFiles, readSurfaceFiles } from "./collect.mjs";
import { runChecksForSurface } from "./checks.mjs";
import { SURFACES, repoRoot } from "./constants.mjs";
import { computeDriftErrors } from "./coverage.mjs";

/** The CLI body — runs the full gate against the real filesystem and calls
 *  `process.exit`. Guarded so that importing this module (e.g. for
 *  `classifyTopLevelDirs`, as the verification steps in tasks 2.6/5.5 do)
 *  never runs a scan or exits as a side effect. */
// Set to `true` the moment `main()`'s body starts, so the entry-guard
// backstop below can detect "this module was the process entry but main()
// never ran" (HEL-993 design.md Decision 3) independently of the strict
// entry comparison.
export let mainRan = false;

export function main() {
  mainRan = true;

  // Validate the table itself before touching the filesystem at all — a
  // malformed SURFACES entry is a defect in the gate's own configuration
  // (skeptic-final-1.md CR1/CR2), and should fail loudly and immediately
  // rather than after a scan that may already have printed something.
  assertSurfacesValid();

  const driftErrors = computeDriftErrors();

  // Access errors (unreadable file, unlistable directory, unreadable
  // import-graph node) accumulate here across every surface (HEL-993
  // design.md Decision 1/1a/2) — reported first, in the same early-exit
  // batch as drift and vacuity, so a read/listing failure is never masked by
  // either.
  const accessErrors = [];

  // Single loop over the surface table: this is the ONE place file lists
  // are built, and the counts below are derived from these SAME lists —
  // never from a second, hand-keyed structure (see the entry's header comment; this is
  // exactly the defect this refactor closes). Positionally paired records
  // (`{ surface, files }`), NOT a lookup keyed by `surface.id` — so a
  // duplicate id (already rejected by `assertSurfacesValid` above) could
  // not silently drop a file list even if that assertion were ever bypassed
  // (skeptic-final-1.md CR2). `files` is filtered to files this run actually
  // READ successfully (HEL-993 design.md Decision 1a) — the reported count
  // and per-surface breakdown below mean "examined", not merely "collected".
  const surfaceRecords = SURFACES.map((surface) => {
    const collected = collectFiles(surface.root, surface.include, [], accessErrors);
    const { readable, textByFile } = readSurfaceFiles(collected, accessErrors);
    return { surface, files: readable, textByFile };
  });

  const allErrors = [];
  for (const { surface, files, textByFile } of surfaceRecords) {
    runChecksForSurface(surface, files, textByFile, accessErrors, allErrors);
  }

  // ── Vacuity check (design.md Decision 2) — a declared surface matching
  //    zero files is a failure, not a passing contribution of zero
  //    violations. Iterates `surfaceRecords` directly (populated for every
  //    entry above), so an entry with no matching files can never be missed
  //    the way a parallel hand-keyed count object could be. Note this now
  //    also fires when EVERY collected file of a surface turned out
  //    unreadable (HEL-993 design.md Decision 1a) — that case reports BOTH
  //    the named access errors above AND this vacuity line, never just the
  //    latter. ─────────────────────────────────────────────────────────
  const vacuousRecords = surfaceRecords.filter((r) => r.files.length === 0);
  const vacuityErrors = vacuousRecords.map(
    ({ surface }) =>
      `VACUOUS SURFACE: "${surface.id}" (root ${relative(repoRoot, surface.root)}) matched zero ` +
      "files. A surface matching nothing means its root has moved, been renamed, or been " +
      "deleted — fix the surface's root, or remove it from SURFACES and reclassify the " +
      "directory in the coverage-drift guard.",
  );

  // Access errors, then drift, then vacuity (HEL-993 design.md Decision 1a):
  // a structural coverage problem is more fundamental than a content
  // violation found within that (possibly wrong) coverage, and a file/
  // directory the gate never actually examined is more fundamental still —
  // none of the three may silently mask another (see `computeDriftErrors`'s
  // doc comment).
  if (accessErrors.length > 0 || driftErrors.length > 0 || vacuityErrors.length > 0) {
    console.error("check-no-credential-in-agent-surface: FAIL\n");
    for (const err of [...accessErrors, ...driftErrors, ...vacuityErrors])
      console.error(`  - ${err}`);
    process.exit(1);
  }

  const totalFilesScanned = surfaceRecords.reduce((sum, r) => sum + r.files.length, 0);

  if (allErrors.length > 0) {
    console.error("check-no-credential-in-agent-surface: FAIL\n");
    for (const err of allErrors) console.error(`  - ${err}`);
    console.error(
      `\n${allErrors.length} violation(s). The agent/chat surface (frontend/src/features/assistant/**) ` +
        "must never import a credential-carrying component or declare a field literally named " +
        '"credential" (HEL-829 design.md Decision 4); fixture/dump and helio-mcp directories ' +
        "must never carry a real-shaped bcrypt hash or a non-placeholder-domain email address " +
        "(HEL-927); helio-mcp files must never carry a hardcoded credential-shaped string " +
        "literal without a synthetic marker (HEL-956); and delivery-evidence files under " +
        "openspec/, docs/ and notes/ must never carry a vendor-prefixed or high-entropy " +
        "credential-shaped value without a synthetic marker, or must have the value elided " +
        "(HEL-846).",
    );
    process.exit(1);
  } else {
    const breakdown = surfaceRecords
      .map(({ surface, files }) => `${files.length} ${surface.id}`)
      .join(", ");
    console.log(
      `check-no-credential-in-agent-surface: OK (${totalFilesScanned} files scanned: ` +
        `${breakdown}, 0 violations)`,
    );
  }
}
