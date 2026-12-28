// Shared helpers of the self-test: process spawning, the `check` counter, plant/cleanup helpers
// and the mutation harness (moved from the entry; the entry's header comment documents the
// self-test). Module state (`failures`, `skippedCases`) lives only here.
import { spawnSync } from "node:child_process";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  readdirSync,
  readFileSync,
  renameSync,
  rmdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { basename, dirname, join, relative } from "node:path";

import { IGNORED_TOP_LEVEL } from "../check-no-credential-in-agent-surface.mjs";
import {
  repoRoot,
  scriptPath,
  fixtureDir,
  plantedFile,
  mcpRoot,
  mcpMovedRoot,
  mcpPlantedFile,
  driftProbeDir,
  mutatedScriptPath,
  hel993McpUnreadableFile,
  hel993ImporterFile,
  hel993ReexportFile,
  hel993CredentialPropFile,
  hel993BfsImporterFile,
  hel993BfsUnreadableFile,
  hel993LockedDir,
  hel993MutatedEntryScriptPath,
  hel846OpenspecPlant,
  hel846DocsPlant,
  hel846MutatedSurfacesScriptPath,
  hel846MutatedChecksScriptPath,
  e2eEvidenceDir,
  e2eMarkerFile,
  e2ePlaceholderFile,
  mutatedIgnoreSetScriptPath,
  SELFTEST_PROBE_DIRS,
} from "./paths.mjs";

/** Writes a HEL-846 plant file, first ensuring its parent directory exists
 *  (evaluation-1.md CR1 — belt-and-braces: even though both plant paths
 *  now sit directly at a permanent surface root, this guard means a future
 *  plant path nested one level deeper can never again turn a missing
 *  directory into a crash rather than a check failure). */
export function writeHel846Plant(path, contents) {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, contents);
}

export function removeHel846Plants() {
  if (existsSync(hel846OpenspecPlant)) rmSync(hel846OpenspecPlant);
  if (existsSync(hel846DocsPlant)) rmSync(hel846DocsPlant);
}

export function removeHel846MutatedScripts() {
  removeMutatedCopy(hel846MutatedSurfacesScriptPath);
  removeMutatedCopy(hel846MutatedChecksScriptPath);
}

// `chmod 000` behaves differently for `root` (reads/lists still succeed) —
// design.md Risks/Trade-offs. Rather than assert a failure that cannot
// occur under root, these cases print an explicit, loud SKIP line. The
// overall self-test does NOT exit 0 claiming full coverage without naming
// which cases were skipped (skeptic-design-2.md non-blocking note).
export const isRoot = typeof process.getuid === "function" && process.getuid() === 0;
export const skippedCases = [];

export function skip(name, reason) {
  skippedCases.push(name);
  console.log(`  SKIP - ${name} (${reason})`);
}

// HEL-996 test-only forced-skip hook (design.md Decision 4). The euid-0
// hard-failure branch below is unreachable on a non-root developer machine
// and on `ubuntu-latest` CI runners, so without a probe it would ship as an
// unexecuted claim -- the exact defect class this ticket exists to close.
// HEL-2298: a forced run runs NO case (the entry goes straight to the final
// summary), so it also hides every real failure and skip; the probes prove the
// summary, not the cases, so a child has no use for them. Only the CI branch
// (exit 1) stops the switch from giving a green run. Outside CI it exits 0, and
// the summary line ("no case ran") is the only sign.
export const forcedSkip = process.env.HEL996_FORCE_SKIP_SELFTEST === "1";
if (forcedSkip) {
  skip(
    "hel996-forced-skip-probe (no case ran)",
    "HEL996_FORCE_SKIP_SELFTEST forced for CI-fatal-branch coverage",
  );
}

export function removeHel993McpUnreadableFile() {
  if (existsSync(hel993McpUnreadableFile)) {
    chmodSync(hel993McpUnreadableFile, 0o644);
    rmSync(hel993McpUnreadableFile);
  }
}

export function removeHel993ImportGraphFiles() {
  if (existsSync(hel993ImporterFile)) rmSync(hel993ImporterFile);
  if (existsSync(hel993ReexportFile)) rmSync(hel993ReexportFile);
}

export function removeHel993CredentialPropFile() {
  if (existsSync(hel993CredentialPropFile)) rmSync(hel993CredentialPropFile);
}

export function removeHel993BfsFiles() {
  if (existsSync(hel993BfsUnreadableFile)) {
    chmodSync(hel993BfsUnreadableFile, 0o644);
    rmSync(hel993BfsUnreadableFile);
  }
  if (existsSync(hel993BfsImporterFile)) rmSync(hel993BfsImporterFile);
}

export function removeHel993LockedDir() {
  if (existsSync(hel993LockedDir)) {
    chmodSync(hel993LockedDir, 0o755);
    rmSync(hel993LockedDir, { recursive: true, force: true });
  }
}

export function removeHel993MutatedEntryScript() {
  removeMutatedCopy(hel993MutatedEntryScriptPath);
}

let failures = 0;

export function runScript() {
  return spawnSync("node", [scriptPath], { cwd: repoRoot, encoding: "utf8" });
}

export function check(name, condition, detail) {
  if (condition) {
    console.log(`  ok - ${name}`);
  } else {
    failures += 1;
    console.error(`  FAIL - ${name}${detail ? `\n    ${detail}` : ""}`);
  }
}

export function plant(contents) {
  mkdirSync(fixtureDir, { recursive: true });
  writeFileSync(plantedFile, contents);
}

export function removePlanted() {
  if (existsSync(plantedFile)) rmSync(plantedFile);
}

export function removeMcpPlantedSecret() {
  if (existsSync(mcpPlantedFile)) rmSync(mcpPlantedFile);
}

export function removeDriftProbe() {
  if (existsSync(driftProbeDir)) rmSync(driftProbeDir, { recursive: true, force: true });
}

/** Removes the HEL-993 case-3 stand-in `helio-mcp/` (the freshly-created
 *  directory holding only `.hel993-only-file.ts`) if a previous run died
 *  mid-case, BEFORE `restoreMcpRootIfMoved()` runs (skeptic-final-1.md CR1).
 *  `restoreMcpRootIfMoved()`'s `!existsSync(mcpRoot)` guard only holds for
 *  HEL-956's case (which never leaves anything at `mcpRoot`); HEL-993's
 *  case 3 renames the real `helio-mcp/` aside AND creates a stand-in in its
 *  place, so a crash inside that window leaves `mcpRoot` occupied by the
 *  stand-in and `restoreMcpRootIfMoved()` would otherwise no-op forever,
 *  then throw `ENOTEMPTY` on the next `renameSync`. Only ever removes when
 *  `mcpMovedRoot` (the parked real directory) exists — that is the sole
 *  evidence a real `helio-mcp/` is safely parked elsewhere, so a real
 *  `helio-mcp/` can never be destroyed by this function. Idempotent. */
export function removeHel993McpStandIn() {
  if (existsSync(mcpMovedRoot) && existsSync(mcpRoot)) {
    chmodSync(mcpRoot, 0o755);
    for (const entry of readdirSync(mcpRoot)) {
      chmodSync(join(mcpRoot, entry), 0o644);
    }
    rmSync(mcpRoot, { recursive: true, force: true });
  }
}

/** Restores `helio-mcp/` from its renamed-aside location if a previous run
 *  died mid-rename. Idempotent: a no-op when nothing is renamed aside. Must
 *  run AFTER `removeHel993McpStandIn()` — see that function's doc comment. */
export function restoreMcpRootIfMoved() {
  if (existsSync(mcpMovedRoot) && !existsSync(mcpRoot)) {
    renameSync(mcpMovedRoot, mcpRoot);
  }
}
export function removeMutatedScript() {
  removeMutatedCopy(mutatedScriptPath);
}

/** The module directory a mutated copy of the entry imports, derived from the copy's own path
 *  (never a glob or pattern). Every mutated copy lives directly under scripts/ and is
 *  `.hel*`-prefixed, and so is its directory, which is also `.gitignore`d. */
export function mutatedModsDir(destPath) {
  if (!destPath.endsWith(".mjs") || dirname(destPath) !== join(repoRoot, "scripts")) {
    throw new Error(`mutatedModsDir: not a mutated-copy path under scripts/: ${destPath}`);
  }
  return destPath.replace(/\.mjs$/, "-mods");
}

/** Removes a mutated entry copy and the module directory written beside it, each by its exact
 *  path. Idempotent. */
export function removeMutatedCopy(destPath) {
  if (existsSync(destPath)) rmSync(destPath);
  const modsDir = mutatedModsDir(destPath);
  if (existsSync(modsDir)) rmSync(modsDir, { recursive: true, force: true });
}
export const guardModulesDir = join(repoRoot, "scripts/check-no-credential-in-agent-surface");
export const MODULE_SPECIFIER_PREFIX = "./check-no-credential-in-agent-surface/";

/** Writes a mutated copy of the real gate with one exact string replacement applied, runs IT
 *  (never the shipped script) as a subprocess, and returns the result. `find` must appear
 *  exactly once across the entry PLUS every module under
 *  scripts/check-no-credential-in-agent-surface/, or this throws — so a case can never
 *  silently degenerate into "ran the unmodified script" if the source shifts under it.
 *
 *  Found in the entry: the entry copy is written to `destPath` and imports the real modules,
 *  exactly as before the split. Found in a module: a mutated copy of the whole module
 *  directory is written to `mutatedModsDir(destPath)`, and the entry copy's module specifiers
 *  are rewritten to it (the count must be non-zero and equal the entry's own specifier count,
 *  so a copy can never silently run the real modules). Set CRED_SELFTEST_LOG_RESOLUTION=1 to
 *  print the file each find string resolved in. */
export function runMutatedScript(find, replace, destPath = mutatedScriptPath) {
  const entry = { file: scriptPath, text: readFileSync(scriptPath, "utf8") };
  const modules = readdirSync(guardModulesDir)
    .filter((name) => name.endsWith(".mjs"))
    .sort()
    .map((name) => {
      const file = join(guardModulesDir, name);
      return { file, text: readFileSync(file, "utf8") };
    });
  const sources = [entry, ...modules];
  const occurrences = sources.reduce((sum, s) => sum + (s.text.split(find).length - 1), 0);
  if (occurrences !== 1) {
    throw new Error(
      `runMutatedScript: expected exactly one occurrence of ${JSON.stringify(find)} across ` +
        `${scriptPath} and ${guardModulesDir}/*.mjs, found ${occurrences}`,
    );
  }
  const hit = sources.find((s) => s.text.includes(find));
  if (process.env.CRED_SELFTEST_LOG_RESOLUTION === "1") {
    console.log(`  resolved - ${relative(repoRoot, hit.file)}`);
  }
  if (hit === entry) {
    writeFileSync(destPath, entry.text.replace(find, replace));
    return spawnSync("node", [destPath], { cwd: repoRoot, encoding: "utf8" });
  }
  const modsDir = mutatedModsDir(destPath);
  const specifierCount = entry.text.split(`"${MODULE_SPECIFIER_PREFIX}`).length - 1;
  const fromPrefix = `from "${MODULE_SPECIFIER_PREFIX}`;
  const rewriteCount = entry.text.split(fromPrefix).length - 1;
  if (rewriteCount === 0 || rewriteCount !== specifierCount) {
    throw new Error(
      `runMutatedScript: rewrote ${rewriteCount} module specifier(s) but the entry has ` +
        `${specifierCount}; a mutated copy would run the real modules`,
    );
  }
  mkdirSync(modsDir, { recursive: true });
  for (const m of modules) {
    const text = m === hit ? m.text.replace(find, replace) : m.text;
    writeFileSync(join(modsDir, basename(m.file)), text);
  }
  writeFileSync(destPath, entry.text.replaceAll(fromPrefix, `from "./${basename(modsDir)}/`));
  return spawnSync("node", [destPath], { cwd: repoRoot, encoding: "utf8" });
}
/** Removes only the self-test's own marker/placeholder files from
 *  `e2e-evidence/`, then removes the directory itself only if empty (C1).
 *  Never recursive; a no-op for a directory the self-test does not own. */
export function removeE2eEvidencePlant() {
  const ownedByUs = existsSync(e2eMarkerFile);
  for (const f of [e2eMarkerFile, e2ePlaceholderFile]) {
    if (existsSync(f)) rmSync(f);
  }
  // rmdir only a directory this self-test planted (marker was present), so a
  // pre-existing empty e2e-evidence/ is never removed.
  if (ownedByUs && readdirSync(e2eEvidenceDir).length === 0) {
    rmdirSync(e2eEvidenceDir);
  }
}

export function removeMutatedIgnoreSetScript() {
  removeMutatedCopy(mutatedIgnoreSetScriptPath);
}

/** Extracts the root-level directory names `.gitignore` ignores, using only
 *  the simple shapes this repo uses: `name/` or `/name/`, no other `/`, no
 *  glob characters, not dot-prefixed, not negated. A future globbed root
 *  pattern would be a false negative here (documented limit, HEL-1369). */
export function parseRootIgnoredDirs(gitignoreText) {
  const names = new Set();
  for (const raw of gitignoreText.split("\n")) {
    const line = raw.trim();
    if (line === "" || line.startsWith("#") || line.startsWith("!")) continue;
    const m = /^\/?([^/*?[\]\\]+)\/$/.exec(line);
    if (m && !m[1].startsWith(".")) names.add(m[1]);
  }
  return names;
}

/** Root-level `.gitignore` directory names the gate's IGNORED_TOP_LEVEL does
 *  not exclude (minus the self-test's own probe dirs). Shared by the real
 *  consistency check and its non-vacuity probe. */
export function rootDirsMissingFromIgnoreSet(gitignoreText) {
  return [...parseRootIgnoredDirs(gitignoreText)].filter(
    (n) => !IGNORED_TOP_LEVEL.has(n) && !SELFTEST_PROBE_DIRS.has(n),
  );
}
/** The number of failed `check` calls so far (read by the entry's final summary). */
export function getFailures() {
  return failures;
}
