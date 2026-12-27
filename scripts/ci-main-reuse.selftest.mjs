#!/usr/bin/env node
// Selftest of the main-result reuse decision (HEL-2294). No network.
//   node scripts/ci-main-reuse.selftest.mjs            every case
//   node scripts/ci-main-reuse.selftest.mjs --mutate   removes one rule at a time and shows that its own cases fail
import { RULES } from "./ci-main-reuse/decide.mjs";
import { cliTests } from "./ci-main-reuse-selftest/cli-cases.mjs";
import { clientTests } from "./ci-main-reuse-selftest/client-cases.mjs";
import { decideTests, ruleCaseTests } from "./ci-main-reuse-selftest/decide-cases.mjs";
import { run } from "./ci-main-reuse-selftest/harness.mjs";
import { mutate } from "./ci-main-reuse-selftest/mutate.mjs";
import { structureTests } from "./ci-main-reuse-selftest/structure-cases.mjs";
import { verdictTests } from "./ci-main-reuse-selftest/verdict-cases.mjs";

if (process.argv.includes("--mutate")) {
  process.exit(await mutate(RULES));
}
ruleCaseTests();
decideTests();
clientTests();
verdictTests();
structureTests();
cliTests();
process.exit((await run("ci-main-reuse selftest")) ? 1 : 0);
