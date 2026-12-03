#!/usr/bin/env node
// Self-test for e2e/support/stateContrast.mjs (HEL-866), on the
// scripts/check-tokens.selftest.mjs pattern: pure-function cases driven
// directly against the exported core, no browser, no disk.
//
// Every "must fail"/"must pass" case asserts on the RATIO NAMED IN THE
// OUTPUT (task 3.7), never on a boolean/exit-code alone -- a guard pointed
// at an unrelated corpus must not be able to pass its own selftest by
// accident.

import { counts } from "./stateContrast-selftest/harness.mjs";
import "./stateContrast-selftest/mutation-cases.mjs";
import "./stateContrast-selftest/composite-cases.mjs";
import "./stateContrast-selftest/focus-cases.mjs";

console.log(`\n${counts.passed} passed, ${counts.failed} failed`);
if (counts.failed > 0) {
  process.exit(1);
}
