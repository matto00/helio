#!/usr/bin/env node
// Selftest of the suite selection (HEL-2334). No network.
import { run } from "./ci-main-reuse-selftest/harness.mjs";
import { areaTests } from "./ci-select-selftest/areas-cases.mjs";
import { branchTests } from "./ci-select-selftest/branch-cases.mjs";
import { cliTests } from "./ci-select-selftest/cli-cases.mjs";
import { costTests } from "./ci-select-selftest/cost-cases.mjs";
import { devTestCases } from "./ci-select-selftest/dev-test-cases.mjs";
import { driftTests } from "./ci-select-selftest/drift-cases.mjs";
import { pathTests } from "./ci-select-selftest/paths-cases.mjs";
import { planTests } from "./ci-select-selftest/plan-cases.mjs";
import { readerTests } from "./ci-select-selftest/reader-cases.mjs";

branchTests();
pathTests();
driftTests();
areaTests();
planTests();
cliTests();
readerTests();
costTests();
devTestCases();
process.exit((await run("ci-select selftest")) ? 1 : 0);
