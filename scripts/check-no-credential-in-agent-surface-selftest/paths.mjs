// Planted/renamed paths and fixed values shared by the self-test's case groups (moved verbatim
// from the entry; the entry's header comment documents the self-test).
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

// This module sits one directory below scripts/, so the repo root is two levels up.
export const repoRoot = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
export const scriptPath = join(repoRoot, "scripts/check-no-credential-in-agent-surface.mjs");
// HEL-996: this self-test's own path, used to spawn itself as a subprocess
// for the forced-skip probe cases (design.md Decision 4).
export const selfPath = join(repoRoot, "scripts/check-no-credential-in-agent-surface.selftest.mjs");
export const fixtureDir = join(repoRoot, "backend/src/test/resources/db/fixtures");
export const plantedFile = join(fixtureDir, ".hel927-selftest-planted.sql");

// HEL-956 additions (design.md Decision 5) — planted/renamed paths for the
// three new cases, run in this fixed order: (1) helio-mcp secret literal,
// (2) drift probe, (3) helio-mcp rename (vacuity). Each is `finally`-guarded
// AND idempotently cleaned up at startup, since a leftover copy would make
// every subsequent run red for an unrelated reason.
export const mcpRoot = join(repoRoot, "helio-mcp");
export const mcpMovedRoot = join(repoRoot, "helio-mcp-hel956-selftest-moved");
export const mcpPlantedFile = join(mcpRoot, ".hel956-selftest-secret.ts");
export const driftProbeDir = join(repoRoot, "hel956-selftest-drift-probe");

// skeptic-final-1.md CR3 — `assertSurfacesValid` (the SURFACES-table shape
// guard: unique ids, known/non-empty `checks`) has no injection hook in the
// shipped gate, by design (design.md Decision 5 rejected exactly this kind
// of self-test-only hook for the vacuity case). The only way to exercise it
// through the real subprocess harness, the same way every other case here
// does, is to run a MUTATED COPY of the script — never the shipped file —
// against a real `helio-mcp/` credential probe, and assert the mutated copy
// throws. The copy is written under `scripts/`, is `.hel956-`-prefixed and
// `.gitignore`d, and is removed in `finally` AND idempotently at startup.
export const mutatedScriptPath = join(repoRoot, "scripts/.hel956-selftest-mutated-surfaces.mjs");

// HEL-993 additions (design.md Decisions 0-4) — planted paths for the new
// unreadable-file/directory, import-graph, credential-property, BFS-read-
// failure and entry-guard cases. Each is `.hel993-`-prefixed, gitignored,
// `finally`-guarded and cleaned idempotently at startup, matching the
// existing convention above.
export const assistantRoot = join(repoRoot, "frontend/src/features/assistant");
export const hel993McpUnreadableFile = join(mcpRoot, ".hel993-unreadable-secret.ts");
export const hel993ImporterFile = join(assistantRoot, ".hel993-importer.ts");
export const hel993ReexportFile = join(assistantRoot, ".hel993-reexport.ts");
export const hel993CredentialPropFile = join(assistantRoot, ".hel993-credential-prop.ts");
export const hel993BfsImporterFile = join(assistantRoot, ".hel993-bfs-importer.ts");
// Deliberately OUTSIDE the assistant surface root (skeptic-final-1.md
// non-blocking note): if this sat under `assistantRoot`, `readSurfaceFiles`
// would catch its unreadability first, making the BFS-specific assertion
// below the only arm that actually exercises `findBannedImport`'s own catch
// site. Living under `frontend/src/shared/` (never collected directly —
// reached only through the import-graph walk) makes BOTH assertions
// site-specific to the BFS catch site.
export const hel993BfsUnreadableFile = join(
  repoRoot,
  "frontend/src/shared/.hel993-bfs-unreadable.ts",
);
export const hel993LockedDir = join(assistantRoot, ".hel993-locked-dir");
export const hel993LockedDirFile = join(hel993LockedDir, "placeholder.ts");
export const hel993MutatedEntryScriptPath = join(
  repoRoot,
  "scripts/.hel993-selftest-mutated-entry.mjs",
);

// HEL-846 additions (design.md Decisions 2/2a/3/4/7) — planted paths for the
// new `deliverySecret` check and its three surfaces (`delivery-evidence`
// (openspec/), `docs`, `notes`). Following design.md Decision 2a: the
// unelided planted value lives ONLY in these untracked, `.gitignore`d
// `.hel846-`-prefixed scratch files, never in a tracked evidence file. Each
// is `finally`-guarded AND cleaned idempotently at startup, matching the
// existing convention above.
//
// Deliberately planted directly at each surface ROOT (`openspec/`, `docs/`,
// `notes/`), NOT inside this change's own in-flight directory
// (`openspec/changes/credential-shaped-string-commit-guard/`) — evaluation-1.md
// CR1 found that the change-directory path breaks the moment `/opsx-archive`
// moves that directory, turning this self-test into a crash (`ENOENT` on
// `writeFileSync`) rather than a check failure, on a step this very change
// just made merge-blocking in CI. `openspec/`, `docs/` and `notes/` are all
// surface roots that exist unconditionally in every checkout, independent of
// any change's name or lifecycle.
export const hel846OpenspecPlant = join(repoRoot, "openspec/.hel846-plant.md");
export const hel846DocsPlant = join(repoRoot, "docs/.hel846-plant.md");
export const hel846NotesPlant = join(repoRoot, "notes/.hel846-plant.md");
export const hel846MutatedSurfacesScriptPath = join(
  repoRoot,
  "scripts/.hel846-selftest-mutated-surfaces.mjs",
);
export const hel846MutatedChecksScriptPath = join(
  repoRoot,
  "scripts/.hel846-selftest-mutated-checks.mjs",
);
// A vendor-prefixed value that structurally matches VENDOR_PREFIX_SECRET_REGEX
// (helio_pat_ + >= 20 chars) — obviously synthetic (repeated hex-shaped
// filler), never a real credential, and carries NO synthetic marker (a
// marker would exempt it and prove nothing).
export const HEL846_VENDOR_VALUE = "helio_pat_" + "a1b2c3d4e5f6".repeat(6);
// A high-entropy value that structurally matches HIGH_ENTROPY_NAMED_SECRET_REGEX
// (>= 32 base64/hex-alphabet chars) when assigned to an identifier ending
// KEY/SECRET/TOKEN/PASSWORD — likewise obviously synthetic and unmarked.
export const HEL846_ENTROPY_VALUE = "a".repeat(44);

// HEL-1369 additions — the gitignored `e2e-evidence/` directory (written by
// e2e/support/evidencePath.ts) may hold a lane's REAL screenshots, so this
// self-test never deletes it recursively (standing constraint C1): it plants
// the directory only when absent, tags it with a marker file, and cleanup
// removes only its own marker/placeholder files and then `rmdir`s the
// directory only if that leaves it empty.
export const e2eEvidenceDir = join(repoRoot, "e2e-evidence");
export const e2eMarkerFile = join(e2eEvidenceDir, ".hel1369-selftest-marker");
export const e2ePlaceholderFile = join(e2eEvidenceDir, ".hel1369-selftest-placeholder");
export const mutatedIgnoreSetScriptPath = join(
  repoRoot,
  "scripts/.hel1369-selftest-mutated-ignore-set.mjs",
);
// The self-test's own probe directories that `.gitignore` lists on purpose and
// that must stay classifiable-as-drift (HEL-956 cases 2/3), so they are
// exempt from the `.gitignore` <-> IGNORED_TOP_LEVEL consistency check.
export const SELFTEST_PROBE_DIRS = new Set([
  "hel956-selftest-drift-probe",
  "helio-mcp-hel956-selftest-moved",
]);
