#!/usr/bin/env node
// Selftest of the nightly browser checks and the release check that reads them (HEL-2306). No network.
//   node scripts/nightly.selftest.mjs            every case
//   node scripts/nightly.selftest.mjs --mutate   edits one rule out of a scratch copy at a time and shows the red case
import { run } from "./ci-main-reuse-selftest/harness.mjs";

if (process.argv.includes("--mutate")) {
  const { mutate } = await import("./nightly-selftest/mutate.mjs");
  process.exit(await mutate());
}
for (const [file, register] of [
  ["results", "resultsTests"],
  ["flaky", "flakyTests"],
  ["gather", "gatherTests"],
  ["tickets", "ticketTests"],
  ["linear", "linearTests"],
  ["release", "releaseTests"],
  ["reporter", "reporterTests"],
  ["structure", "structureTests"],
  ["proof", "proofTests"],
]) {
  // `--mutate` runs only the case file that holds the case it expects to go red.
  const only = process.env.NIGHTLY_CASES;
  if (only && only !== file) continue;
  (await import(`./nightly-selftest/${file}-cases.mjs`))[register]();
}
process.exit((await run("nightly selftest")) ? 1 : 0);
