#!/usr/bin/env node
// Self-test for the HEL-927 fixture-scan addition to
// scripts/check-no-credential-in-agent-surface.mjs. Unlike
// check-dependabot-groups.selftest.mjs, the target script isn't structured
// as an importable pure function -- it's a top-level CLI that reads the real
// filesystem and calls process.exit -- so this drives it exactly as Husky
// does: as a real subprocess against a real, temporary file planted under
// the newly-covered path (backend/src/test/resources/db/fixtures/), one
// case at a time. The planted file is removed in a `finally` so a failed
// assertion never leaves a stray fixture behind.
//
// Follows the check-openspec-hygiene.selftest.mjs convention: a standalone
// script, not a jest test (the jest gate is vacuous inside a worktree --
// HEL-880 -- which is exactly where these gates are verified).

import {
  removePlanted,
  removeMcpPlantedSecret,
  removeDriftProbe,
  removeHel993McpStandIn,
  restoreMcpRootIfMoved,
  removeMutatedScript,
  removeHel993McpUnreadableFile,
  removeHel993ImportGraphFiles,
  removeHel993CredentialPropFile,
  removeHel993BfsFiles,
  removeHel993LockedDir,
  removeHel993MutatedEntryScript,
  removeHel846Plants,
  removeHel846MutatedScripts,
  removeMutatedIgnoreSetScript,
  removeE2eEvidencePlant,
  getFailures,
  skippedCases,
  forcedSkip,
} from "./check-no-credential-in-agent-surface-selftest/harness.mjs";
import { runFixtureCases } from "./check-no-credential-in-agent-surface-selftest/fixture-cases.mjs";
import { runHel956Cases } from "./check-no-credential-in-agent-surface-selftest/hel956-cases.mjs";
import { runHel993Cases } from "./check-no-credential-in-agent-surface-selftest/hel993-cases.mjs";
import { runHel846Cases } from "./check-no-credential-in-agent-surface-selftest/hel846-cases.mjs";
import { runHel996Cases } from "./check-no-credential-in-agent-surface-selftest/hel996-cases.mjs";
import { runHel1369Cases } from "./check-no-credential-in-agent-surface-selftest/hel1369-cases.mjs";

// Startup cleanup (idempotent) — see design.md Decision 5 / Gate-Chain
// checklist: a crashed prior run must not poison this one.
removeMcpPlantedSecret();
removeDriftProbe();
removeHel993McpStandIn();
restoreMcpRootIfMoved();
removeMutatedScript();
removeHel993McpUnreadableFile();
removeHel993ImportGraphFiles();
removeHel993CredentialPropFile();
removeHel993BfsFiles();
removeHel993LockedDir();
removeHel993MutatedEntryScript();
removeHel846Plants();
removeHel846MutatedScripts();
removeMutatedIgnoreSetScript();
// Only ever touches marker-owned files in e2e-evidence/ (C1).
removeE2eEvidencePlant();

// A forced-skip run (HEL-996's probe of the summary below) runs no case.
const caseGroups = forcedSkip
  ? []
  : [
      runFixtureCases,
      runHel956Cases,
      runHel993Cases,
      runHel846Cases,
      runHel996Cases,
      runHel1369Cases,
    ];

try {
  for (const run of caseGroups) run();
} finally {
  removePlanted();
  removeMcpPlantedSecret();
  removeDriftProbe();
  removeHel993McpStandIn();
  restoreMcpRootIfMoved();
  removeMutatedScript();
  removeHel993McpUnreadableFile();
  removeHel993ImportGraphFiles();
  removeHel993CredentialPropFile();
  removeHel993BfsFiles();
  removeHel993LockedDir();
  removeHel993MutatedEntryScript();
  removeHel846Plants();
  removeHel846MutatedScripts();
  removeMutatedIgnoreSetScript();
  removeE2eEvidencePlant();
}

if (getFailures() > 0) {
  console.error(
    `\ncheck-no-credential-in-agent-surface.selftest: FAIL (${getFailures()} failure(s))`,
  );
  process.exit(1);
} else if (skippedCases.length > 0) {
  // A silent skip would be exactly the defect class this ticket exists to
  // close (design.md Risks/Trade-offs) — never claim full coverage without
  // naming what was skipped and why (skeptic-design-2.md non-blocking note).
  //
  // HEL-996: a skip reaching a merge-blocking CI run must never be reported
  // as success -- that is precisely how the euid-0 branch dodged coverage
  // for HEL-846's CI wiring (design.md Decisions 2-3). Key this on the
  // accumulated `skippedCases` list, not on `isRoot`, so any future skip
  // reason inherits the guard for free. Outside CI (a developer legitimately
  // running as root locally) this remains a visible, non-fatal skip at
  // exit 0, so the local hook stays usable.
  const skipSummary = `${skippedCases.length} case(s) skipped: ${skippedCases.join("; ")}`;
  if (process.env.CI) {
    console.error(
      `\ncheck-no-credential-in-agent-surface.selftest: FATAL SKIP IN CI (${skipSummary}) -- ` +
        `a skipped case can never be reported as coverage in a merge-blocking run.`,
    );
    process.exit(1);
  }
  console.log(`\ncheck-no-credential-in-agent-surface.selftest: OK WITH SKIPS (${skipSummary})`);
} else {
  console.log("\ncheck-no-credential-in-agent-surface.selftest: OK");
}
