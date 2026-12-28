#!/usr/bin/env node
// Holds a change to the test rules in CONTRIBUTING.md ("## Test rules"), as far as a script can see them (HEL-2305).
// It judges only the tests and files the change adds or removes, and runs no code from the tree.
//
//   node scripts/check-test-rules.mjs                       CI: HEAD^1..HEAD; locally: merge base with origin/main..index
//   node scripts/check-test-rules.mjs --base A --head B     two commits
import { runCheck } from "./check-test-rules/run.mjs";

const NOT_SEEN =
  "Not checked here (see CONTRIBUTING.md, Test rules): whether a label, reason, survivor or note is true; " +
  "protected subjects; the two time limits.";

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 2) {
    const name = /^--(base|head)$/.exec(argv[i])?.[1];
    if (!name || !argv[i + 1]) {
      console.error(
        `check-test-rules: unknown arguments: ${argv.join(" ")} (use --base <ref> --head <ref>)`,
      );
      process.exit(1);
    }
    args[name] = argv[i + 1];
  }
  return args;
}

const result = runCheck({
  cwd: process.cwd(),
  env: process.env,
  ...parseArgs(process.argv.slice(2)),
});
console.log(
  `check-test-rules: ${result.mode}, base ${result.baseSha ?? "-"}, head ${result.headName ?? "-"}, ` +
    `${result.compared} test file(s) compared`,
);
for (const note of result.notes) console.log(`  note: ${note}`);
console.log(NOT_SEEN);
if (result.failures.length > 0) {
  console.error(`\ncheck-test-rules: FAILED, ${result.failures.length} finding(s)\n`);
  for (const failure of result.failures) console.error(`  [${failure.rule}] ${failure.message}`);
  process.exit(1);
}
console.log("check-test-rules: OK");
