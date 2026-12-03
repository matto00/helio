#!/usr/bin/env node
// HEL-829 tasks.md 3.1/3.2 (design.md Decision 4a) — the mechanical,
// "demonstrated red" enforcement that the credential-carrying components/
// values can never structurally reach the agent/chat surface.
//
// HEL-927 added a second surface (fixture/dump directories) after HEL-904's
// delivery committed a real `pg_dump` fixture carrying 594 real bcrypt
// password hashes and real email addresses — this script was scoped only to
// the frontend assistant surface and reported green throughout.
//
// HEL-956 restructured the script around a declared `SURFACES` table (see
// below) after the gate scanned ZERO files of a change (HEL-886) whose
// entire premise was credential containment on the `helio-mcp/**` surface —
// a green result over code the gate never examined. That table is now the
// single source of truth for what this gate covers; do not add a check that
// scans a path outside it. HEL-956 also added a coverage-drift guard (a new
// top-level repo directory must be explicitly classified) and made a
// zero-file surface a hard failure, so "scanned nothing" can never again be
// indistinguishable from "found nothing".
//
// **The table is load-bearing, not decorative.** Every entry's `include`
// and `checks` are dispatched from a single loop (`collectFiles` +
// `runChecksForSurface`), and the per-surface/total counts are derived from
// that SAME loop's file lists, paired positionally (`{ surface, files }`
// records, not a lookup keyed by the hand-written `id` string) — so there
// is no second, hand-keyed place that repeats an id string ANYWHERE in this
// file, including the file-list lookup itself. This closes three siblings
// of the same defect class, found across two review rounds:
//   1. (f17e9781) A `surfaceCounts` object literal keyed by hand-written id
//      strings let a `SURFACES` entry with no matching key silently
//      contribute `undefined` (not `0`) to the vacuity check.
//   2. (skeptic-final-1.md CR1) `runChecksForSurface` dispatched on
//      `surface.checks.includes(name)` with no validation that `name` was a
//      real check — a typo'd or renamed check name (or an empty `checks`
//      array) silently ran zero checks over a surface that still counted
//      toward the OK line.
//   3. (skeptic-final-1.md CR2) The per-surface file lists were held in a
//      `Map` keyed by `surface.id` — a second `SURFACES` entry reusing an
//      existing id silently overwrote (dropped) that surface's real file
//      list while still reporting a plausible-looking breakdown line.
// `assertSurfacesValid` (below) closes 2 and 3 by validating `SURFACES`
// itself — unique ids, and every `checks` entry drawn from `KNOWN_CHECKS` —
// before any scan runs, mirroring what `collectFiles` already does for an
// unrecognized `include` value (throws). The positional `{ surface, files }`
// pairing closes 3 structurally as well, independent of the assertion.
// Any future surface MUST go through `SURFACES` alone — do not add a
// parallel count, file list, or check-dispatch table anywhere else in this
// file.
//
// Generic token-shaped secret strings (`helio_pat_`, `sk-ant-`,
// `*_KEY`/`*_SECRET`/`*_TOKEN` assignments) on the `delivery-evidence`/
// `docs`/`notes` surfaces are caught by the `deliverySecret` check (HEL-846,
// see below). This script's `mcp`-surface secret-literal check (added for
// the `mcp` surface, see Decision 4a below) stays narrower and permanent —
// scoped to `helio-mcp/**` only, where a real PAT client credential would
// actually leak — and is a separate, unmodified check from `deliverySecret`.
//
// ── Surface table (coverage source of truth) ──────────────────────────────
//
// Every file this gate scans is reached through exactly one entry below.
// Each surface: `{ id, root, include, checks }`.
//   - `include` selects the file-inclusion rule: `"sourceNonTest"` (non-test
//     `.ts`/`.tsx` only) or `"allNonBinary"` (every file except the binary
//     extensions in `BINARY_FIXTURE_EXTENSIONS`).
//   - `checks` lists which of the independent checks below apply to this
//     surface's files: `importGraph`, `credentialProp`, `bcrypt`, `email`,
//     `secretLiteral`, `deliverySecret`.
//
//   assistant-surface  — frontend/src/features/assistant/**
//                        include: sourceNonTest
//                        checks: importGraph, credentialProp
//   fixture            — backend/src/test/resources/**
//                        include: allNonBinary
//                        checks: bcrypt, email
//   mcp                — helio-mcp/**, excluding node_modules/ and dist/
//                        include: allNonBinary
//                        checks: secretLiteral, bcrypt, email
//   delivery-evidence  — openspec/** (HEL-846)
//                        include: allNonBinary
//                        checks: deliverySecret
//   docs               — docs/** (HEL-846)
//                        include: allNonBinary
//                        checks: deliverySecret
//   notes              — notes/** (HEL-846)
//                        include: allNonBinary
//                        checks: deliverySecret
//
// The `mcp` surface deliberately does NOT get `importGraph` or
// `credentialProp` (design.md Decision 3): `helio-mcp` declares fields
// literally named `credential` in order to REJECT them (see
// `restDataSourceSchema.ts`/`connectorSchema.ts`), and the import-graph walk
// hunts for banned React components that cannot exist in an MCP server.
//
// HEL-846 added the `delivery-evidence`/`docs`/`notes` surfaces and the
// `deliverySecret` check — the generic, token-shaped-secret backstop that
// this file's earlier surfaces' own comments and the `scripts`/`backend`
// coverage-table entries used to point at as a FUTURE ticket. It is
// implemented here now, not elsewhere: no sibling script, one more
// `SURFACES` entry per tree, dispatched through the same
// `collectFiles`/`runChecksForSurface` loop as everything else.
//
// ── Coverage-drift guard ───────────────────────────────────────────────────
//
// Every top-level directory in the repo must classify into exactly one of:
//   - COVERED   — a declared surface root is at/inside/beneath it and covers
//                 the whole directory (today: `helio-mcp`, `openspec`,
//                 `docs`, `notes`).
//   - PARTIAL   — a declared surface root is beneath it but the rest is
//                 deliberately not scanned; requires a `PARTIAL_COVERAGE`
//                 entry naming the scanned subtree and why the rest isn't
//                 (today: `frontend`, `backend`).
//   - UNSCANNED — requires an `ACKNOWLEDGED_UNSCANNED` entry with a one-line
//                 reason (today: `e2e`, `infra`, `schemas`, `scripts`, `shared-test-fixtures`).
// A directory in none of the three fails the gate loudly. This is what
// keeps a newly-added top-level directory from silently escaping coverage.
//
// Two categories are skipped before classification (never require an
// entry): dot-prefixed directories, and a hardcoded `IGNORED_TOP_LEVEL` set
// of names that are never committed. `IGNORED_TOP_LEVEL` is a hand-derived
// duplicate of the root-matching directory patterns in `.gitignore` --
// both UNANCHORED (`name/`) and ANCHORED (`/name/`) forms match a root-level
// directory, so both count -- deliberately hardcoded rather than parsed from
// `.gitignore` or resolved via `git check-ignore`, because both of those
// require either fragile ad-hoc gitignore-semantics parsing (anchoring,
// negation, globs) or a git invocation this gate otherwise has no need for.
// That is an accepted trade-off: a *committed* directory sharing one of
// these seven names would be skipped, but since each is a `.gitignore`
// entry, that can't happen without someone first force-committing a
// directory the repo already ignores. The duplication is checked
// mechanically instead: the self-test (HEL-1369) parses `.gitignore` and
// fails in either direction of mismatch.
//
//   name                | .gitignore line
//   --------------------|----------------
//   node_modules        | 6   (node_modules/)
//   dist                | 8   (dist/)
//   build               | 10  (build/)
//   coverage            | 23  (coverage/)
//   playwright-report   | 24  (playwright-report/)
//   test-results        | 25  (test-results/)
//   e2e-evidence        | 107 (/e2e-evidence/, HEL-1363)
//
// `target` and `out` are deliberately EXCLUDED from this set: `.gitignore`
// line 11 is the ANCHORED `backend/target/` (does not ignore a root-level
// `target/`), and `out` does not appear in `.gitignore` at all — a
// root-level `target/` or `out/` SHOULD trip the drift guard.
//
// Whenever a new root-directory pattern is added to `.gitignore`,
// add it to `IGNORED_TOP_LEVEL` in the same commit, or the drift guard will
// (correctly) start failing on that directory's presence.
//
// Known residual limits of the drift guard (deliberately out of scope, not
// silently missing): it classifies DIRECTORIES only — top-level FILES
// (`.env.example`, `Dockerfile`, `package-lock.json`, `README.md`, etc.) are
// never classified. Dot-prefixed directories (`.github`, `.husky`,
// `.claude`, `.concertino`, etc.) are always skipped, never classified
// either way.
//
// Other known residual limits (skeptic-final-1.md CR1, kept honestly
// documented rather than silently widening scope beyond each check's
// stated ticket):
//   - The `credential` text-pattern scan is an exact-word match on the
//     literal name `credential` only — a renamed carrier (`apiKey`, `secret`,
//     `token`, etc.) is NOT caught by this check.
//   - `extractRelativeImports` only walks RELATIVE import specifiers
//     (`./x`/`../y/z`); a non-relative (bare package / alias) specifier is
//     never resolved or followed.
//   - The secret-literal check (added for `mcp`) is entropy/length-gated,
//     not a general secret scanner; see Decision 4a below for its bound and
//     why a bare-prefix rule was rejected.
//   - The `deliverySecret` check (HEL-846) is likewise not a general secret
//     scanner: it does not catch a low-entropy real password (the vendor
//     rule requires the `helio_pat_`/`sk-ant-` prefix; the high-entropy rule
//     requires >= 32 alphabet-pure characters), and it does not catch a
//     credential written with neither a known vendor prefix nor a
//     credential-named identifier — concretely, a `helio_session` cookie
//     value pasted inside a `curl` transcript has no vendor prefix and no
//     `KEY`/`SECRET`/`TOKEN`/`PASSWORD`-suffixed identifier next to it, and
//     is not caught by either rule.
//
// Run standalone first against the pre-existing tree (before wiring into
// Husky) to confirm zero false positives — design.md's Gate-Chain
// Implications Checklist "first run" answer for this script.
//
// ── HEL-993: paths closed (all mutation-verified; see tasks.md 3.1) ───────
//
// HEL-956's own review found three residual "silence reads as green" paths
// left for HEL-993 (recorded on that ticket, NOT in this header — the
// entry-guard comment used to incorrectly claim otherwise). HEL-993 closed
// all three, plus a fourth found by its own design gate:
//   1. A file `readFileSync` cannot read is now a hard failure
//      (`readSurfaceFiles`), excluded from the reported count, instead of a
//      silent `continue` that still counted it as scanned.
//   2. A file reached through the import-graph BFS that cannot be read is
//      likewise a hard failure (`findBannedImport`), not a silent `continue`
//      that let "no banned import found" go unproven.
//   3. A directory `readdirSync` cannot list is likewise a hard failure
//      (`collectFiles`) — the missing-surface-root case (`ENOENT` at the
//      root only) stays tolerated and still routes to the vacuity check.
//   4. The entry guard is now fail-closed in shape: an independent basename
//      backstop (see the bottom of this file) fires if this module was the
//      process entry but `main()` never ran.
// These are DIFFERENT from, and do not replace, the three unrelated,
// still-true limits in "Other known residual limits" below.

import { realpathSync } from "node:fs";
import { basename } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

import { main, mainRan } from "./check-no-credential-in-agent-surface/run.mjs";

// The module's public surface stays at this path (the selftest and verification steps import it).
export {
  IGNORED_TOP_LEVEL,
  classifyTopLevelDirs,
} from "./check-no-credential-in-agent-surface/coverage.mjs";

// Entry guard: only run the CLI body when this file is the actual process
// entry point, not merely imported (e.g. for `classifyTopLevelDirs`, as the
// verification steps in tasks 2.6/5.5 do). Compares REALPATH-resolved
// `file://` URLs rather than a raw string/URL comparison
// (``import.meta.url === `file://${process.argv[1]}` ``), because that raw
// form evaluates false — silently never running `main()` — for a path
// containing a percent-encoded character (e.g. a space) or an invocation
// through a symlink, both of which `pathToFileURL` normalizes and
// `realpathSync` resolves away. Neither is reachable from this repo's own
// Husky invocation today. HEL-993 closed the residual shape risk this
// comment used to claim was "fixed rather than left as a documented
// residual limit": that claim was true for symlinks/percent-encoding, but
// the guard was still fail-OPEN in shape — if this comparison were ever
// false while this module WAS the process entry (a future refactor, a
// runtime path-normalization change, etc.), the process would exit 0
// having printed nothing. The independent backstop below closes that shape;
// see it for what actually changed.
const entryArg = process.argv[1];
const entryRealPath = entryArg ? realpathSync(entryArg) : null;
if (entryRealPath && import.meta.url === pathToFileURL(entryRealPath).href) {
  main();
}

// HEL-993 design.md Decision 3 — an independent, DELIBERATELY WEAKER
// fail-closed backstop: basename-only, not realpath-resolved-URL equality.
// It must NOT reuse the strict comparison's expression above, or a defect in
// that expression would mask itself here too — the whole point is an
// independently-computed answer to "was this module plausibly the process
// entry?". If it was (by this weaker test) and `main()` never actually ran,
// that is exactly the silent-zero-exit shape this ticket exists to close:
// print a diagnostic and exit non-zero instead. This is a backstop, never
// the primary guard — it is weaker on purpose (it would false-positive on a
// same-basename importer, which the strict guard above does not), so it
// only fires once the strict guard has already failed to set `mainRan`.
if (
  entryRealPath &&
  !mainRan &&
  basename(entryRealPath) === basename(fileURLToPath(import.meta.url))
) {
  console.error(
    "check-no-credential-in-agent-surface: FATAL — this module was the process entry point " +
      "(argv[1] shares its basename with this module) but main() never ran; the entry-guard " +
      "comparison must have evaluated false. Refusing to exit 0 silently.",
  );
  process.exit(1);
}
