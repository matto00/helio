#!/usr/bin/env node
// Self-test for scripts/e2e-shard.mjs (HEL-1361). Pure-function cases plus one CLI case; no
// Playwright, no servers. Each "must fail" case asserts on the FILE NAMED in the error, and the
// mutation cases prove the exact-once check is failable (a partition that drops/duplicates a file
// must be rejected) rather than vacuously green.
import { counts } from "./e2e-shard-selftest/harness.mjs";
// Each case module runs its cases on import, in the original order.
import "./e2e-shard-selftest/partition-cases.mjs";
import "./e2e-shard-selftest/report-cases.mjs";
import "./e2e-shard-selftest/weights-cases.mjs";
import "./e2e-shard-selftest/part-cases.mjs";

console.log(`${counts.n} e2e-shard selftest cases passed`);
