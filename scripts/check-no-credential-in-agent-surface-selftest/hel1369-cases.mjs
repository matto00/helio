// Case group of the credential-surface guard self-test (moved verbatim from the entry).
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { IGNORED_TOP_LEVEL } from "../check-no-credential-in-agent-surface.mjs";
import {
  runScript,
  check,
  runMutatedScript,
  removeE2eEvidencePlant,
  removeMutatedIgnoreSetScript,
  parseRootIgnoredDirs,
  rootDirsMissingFromIgnoreSet,
} from "./harness.mjs";
import {
  repoRoot,
  e2eEvidenceDir,
  e2eMarkerFile,
  e2ePlaceholderFile,
  mutatedIgnoreSetScriptPath,
} from "./paths.mjs";

export function runHel1369Cases() {
  // ── HEL-1369: gitignored e2e-evidence/ must not trip the drift guard ────
  // Runs last, after every earlier probe case has removed its directory, so a
  // leftover probe cannot make these red for the wrong reason (and every
  // assertion names `e2e-evidence` specifically).
  console.log("case: e2e-evidence/ present (planted only if absent) -> real gate PASS");
  const e2eAlreadyPresent = existsSync(e2eEvidenceDir);
  if (!e2eAlreadyPresent) {
    mkdirSync(e2eEvidenceDir);
    writeFileSync(e2eMarkerFile, "hel1369 selftest marker\n");
    writeFileSync(e2ePlaceholderFile, "hel1369 selftest placeholder\n");
  }
  const e2eReal = runScript();
  check("real gate exits 0 with e2e-evidence/ present", e2eReal.status === 0, e2eReal.stderr);
  check(
    "real gate does not mention e2e-evidence",
    !e2eReal.stderr.includes("e2e-evidence"),
    e2eReal.stderr,
  );

  console.log("case: mutated gate without the e2e-evidence entry -> FAIL (pre-fix behavior)");
  const e2eMutated = runMutatedScript(
    '  "test-results",\n  "e2e-evidence",\n]);',
    '  "test-results",\n]);',
    mutatedIgnoreSetScriptPath,
  );
  check("mutated gate exits 1", e2eMutated.status === 1, e2eMutated.stderr);
  check(
    "mutated gate names COVERAGE DRIFT for e2e-evidence",
    e2eMutated.stderr.includes('COVERAGE DRIFT: top-level directory "e2e-evidence"'),
    e2eMutated.stderr,
  );
  removeMutatedIgnoreSetScript();
  removeE2eEvidencePlant();

  // ── HEL-1369: .gitignore root-dir patterns vs IGNORED_TOP_LEVEL ─────────
  console.log("case: .gitignore root directory patterns match IGNORED_TOP_LEVEL");
  const gitignoreText = readFileSync(join(repoRoot, ".gitignore"), "utf8");
  const missingFromSet = rootDirsMissingFromIgnoreSet(gitignoreText);
  check(
    "every root-level .gitignore directory is in IGNORED_TOP_LEVEL",
    missingFromSet.length === 0,
    `not excluded by the gate: ${missingFromSet.join(", ")}`,
  );
  const parsedRoot = parseRootIgnoredDirs(gitignoreText);
  const missingFromGitignore = [...IGNORED_TOP_LEVEL].filter((n) => !parsedRoot.has(n));
  check(
    "every IGNORED_TOP_LEVEL name is a root-level .gitignore directory pattern",
    missingFromGitignore.length === 0,
    `not in .gitignore: ${missingFromGitignore.join(", ")}`,
  );

  // Non-vacuity: the parser must actually report an extra root pattern.
  const syntheticMissing = rootDirsMissingFromIgnoreSet(gitignoreText + "\n/zz-probe/\n");
  check(
    "parser reports a synthetic extra root pattern (check is not vacuous)",
    syntheticMissing.includes("zz-probe"),
    JSON.stringify(syntheticMissing),
  );
}
