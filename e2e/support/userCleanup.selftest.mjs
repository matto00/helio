#!/usr/bin/env node
// HEL-1301 self-test for e2e/support/userCleanupCore.cjs: the cleanup can only ever target the ids
// a run recorded. Pure: no DB, no browser. `HEL1301_CORE_PATH` points the test at a mutated copy of
// the core (used by the mutation proof in the change's measurements.md); unset = the real module.

import { counts } from "./userCleanup-selftest/harness.mjs";
import "./userCleanup-selftest/refusals.mjs";
import "./userCleanup-selftest/sql.mjs";
import "./userCleanup-selftest/registry-read.mjs";
import "./userCleanup-selftest/scrub.mjs";
import "./userCleanup-selftest/uploads.mjs";
import "./userCleanup-selftest/post-commit.mjs";
import "./userCleanup-selftest/delete-registry.mjs";

console.log(`\n${counts.passed} passed, ${counts.failed} failed`);
process.exit(counts.failed === 0 ? 0 : 1);
