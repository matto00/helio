// File collection, up-front reads and the SURFACES shape guard (moved verbatim from the entry).
import { readdirSync, readFileSync } from "node:fs";
import { extname, join, relative } from "node:path";

import {
  BINARY_FIXTURE_EXTENSIONS,
  KNOWN_CHECKS,
  PRUNED_SUBDIR_NAMES,
  SURFACES,
  repoRoot,
} from "./constants.mjs";

function isSourceFile(path) {
  return (path.endsWith(".ts") || path.endsWith(".tsx")) && !path.endsWith(".d.ts");
}

function isTestFile(path) {
  return path.includes(".test.") || path.includes(".spec.") || path.includes("/test/");
}

/** Recursively collects every file under `dir` matching `include`
 *  (`"sourceNonTest"` — non-test `.ts`/`.tsx` only; `"allNonBinary"` — every
 *  file except `BINARY_FIXTURE_EXTENSIONS`), pruning `PRUNED_SUBDIR_NAMES`.
 *  Tolerates a MISSING `dir` at the surface ROOT only (`ENOENT` when
 *  `isRoot`) — a surface root that doesn't exist in every checkout, or one
 *  that's been moved/renamed/deleted, doesn't crash the gate; it fails the
 *  vacuity check instead (see below), which is the loud failure this ticket
 *  wants in that case. Any OTHER `readdirSync` failure — a directory that
 *  exists but can't be listed (permission denial, `ENOTDIR`), or an `ENOENT`
 *  below the root from a directory that vanished mid-walk — is a hard
 *  failure appended to `accessErrors` (HEL-993 design.md Decision 0 /
 *  skeptic-design-2.md non-blocking note): that directory's files were never
 *  collected, so the reported count would otherwise silently undercount
 *  without tripping the vacuity check (the surface is usually still
 *  non-empty from its OTHER files). This is the single file-collection path
 *  for every surface (see the entry's header comment, "the table is load-bearing") —
 *  there is no second walker with different error behavior. */
export function collectFiles(dir, include, out, accessErrors, isRoot = true) {
  let entries;
  try {
    entries = readdirSync(dir, { withFileTypes: true });
  } catch (err) {
    if (!(isRoot && err.code === "ENOENT")) {
      accessErrors.push(
        `${relative(repoRoot, dir)}: cannot list directory (${err.code ?? err.message})`,
      );
    }
    return out;
  }
  for (const entry of entries) {
    if (PRUNED_SUBDIR_NAMES.has(entry.name)) continue;
    const full = join(dir, entry.name);
    if (entry.isDirectory()) {
      collectFiles(full, include, out, accessErrors, false);
    } else if (include === "sourceNonTest") {
      if (isSourceFile(full) && !isTestFile(full)) out.push(full);
    } else if (include === "allNonBinary") {
      if (!BINARY_FIXTURE_EXTENSIONS.has(extname(full).toLowerCase())) out.push(full);
    } else {
      throw new Error(`collectFiles: unknown include rule "${include}"`);
    }
  }
  return out;
}

/** Reads every collected file's text exactly once, up front (HEL-993
 *  design.md Decision 1). A file that fails to read is appended to
 *  `accessErrors` naming the file and `err.code`/`err.message`, and is
 *  EXCLUDED from the returned `readable` list — so the reported scan count
 *  and per-surface breakdown (both derived from `surfaceRecords[].files`,
 *  never from a separate read-call tally) mean "examined", not merely
 *  "collected". `findBannedImport` below independently re-reads a file
 *  reached through the import-graph walk (including, for the root file,
 *  the SAME file already read here) — that is a harmless second read of
 *  code already covered by this surface's file list, not a double count:
 *  the count comes from `surfaceRecords[].files`, never from read calls. */
export function readSurfaceFiles(files, accessErrors) {
  const readable = [];
  const textByFile = new Map();
  for (const file of files) {
    try {
      textByFile.set(file, readFileSync(file, "utf8"));
      readable.push(file);
    } catch (err) {
      accessErrors.push(
        `${relative(repoRoot, file)}: cannot read file (${err.code ?? err.message})`,
      );
    }
  }
  return { readable, textByFile };
}

/** Validates the shape of `SURFACES` itself, before any scan runs: every
 *  `id` is unique, and every entry's `checks` is non-empty and drawn only
 *  from `KNOWN_CHECKS`. Throws — a malformed `SURFACES` entry is a defect in
 *  the gate's own configuration, not a finding about the code it scans, the
 *  same class of failure `collectFiles` already throws on for an
 *  unrecognized `include`. Closes skeptic-final-1.md CR1 (a typo'd/unknown
 *  check name, or an empty `checks` array, silently ran zero checks while
 *  the surface still counted toward a green OK line) and backstops CR2
 *  (a duplicate id) with a clear, named error rather than a confusing
 *  double-counted breakdown line. */
export function assertSurfacesValid() {
  const seenIds = new Set();
  for (const surface of SURFACES) {
    if (seenIds.has(surface.id)) {
      throw new Error(`SURFACES: duplicate id "${surface.id}" — every surface id must be unique`);
    }
    seenIds.add(surface.id);

    if (surface.checks.length === 0) {
      throw new Error(`SURFACES: surface "${surface.id}" declares an empty "checks" array`);
    }
    for (const check of surface.checks) {
      if (!KNOWN_CHECKS.has(check)) {
        throw new Error(
          `SURFACES: surface "${surface.id}" declares unrecognized check "${check}" — ` +
            `known checks are: ${[...KNOWN_CHECKS].join(", ")}`,
        );
      }
    }
  }
}
