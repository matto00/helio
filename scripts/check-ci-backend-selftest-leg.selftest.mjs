#!/usr/bin/env node
// Selftest for scripts/check-ci-backend-selftest-leg.mjs: passes on the real ci.yml, and fails on mutated copies (the
// selftest step moved, removed or rewired, max-parallel changed, matrix removed).
// The leg numbers come from the workflow, so a change of the leg count needs no edit here.
import { readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { checkText } from "./check-ci-backend-selftest-leg.mjs";

let failed = 0;
const rec = (name, ok, detail = "") => {
  if (!ok) failed++;
  process.stdout.write(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}\n`);
};
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const real = readFileSync(join(root, ".github", "workflows", "ci.yml"), "utf8");

const base = checkText(real);
rec("real ci.yml passes", base.length === 0, base.join("; "));

const swap = (from, to, text = real) => {
  if (!text.includes(from)) throw new Error(`selftest anchor missing in ci.yml: ${from}`);
  return text.replace(from, to);
};
/** One problem, matching `pattern`. */
const one = (name, text, pattern) => {
  const problems = checkText(text);
  rec(name, problems.length === 1 && pattern.test(problems[0]), problems.join("; "));
};

const fromBackendJob = (pattern) => {
  const found = pattern.exec(real.split(/^ {2}backend:\s*$/m)[1] ?? "");
  if (!found) throw new Error(`selftest: the ci.yml backend job has no match for ${pattern}`);
  return found[1];
};
const list = fromBackendJob(/^\s*shard: \[([^\]]*)\]/m);
const ids = list.split(",").map(Number);
const legs = ids.length;
const parallel = Number(fromBackendJob(/^\s*max-parallel: (\d+)/m));
// The first occurrence of each anchor in the file belongs to the backend job.
const matrix = `shard: [${list}]`;
const maxParallel = `      max-parallel: ${parallel}\n`;

one(
  "leg list extended: fails for max-parallel, naming both values",
  swap(matrix, `shard: [${list}, ${Math.max(...ids) + 1}]`),
  new RegExp(`\`max-parallel\` is ${parallel} .* ${legs + 1} legs`),
);
one(
  "max-parallel differs from the leg count: fails naming both values",
  swap(maxParallel, `      max-parallel: ${legs - 1}\n`),
  new RegExp(`\`max-parallel\` is ${legs - 1} .* ${legs} legs`),
);
const unthrottled = checkText(swap(maxParallel, ""));
rec("max-parallel absent: passes", unthrottled.length === 0, unthrottled.join("; "));
one(
  "matrix not a literal list: fails",
  swap(matrix, "shard: ${{ fromJSON(inputs.x) }}"),
  /no `shard/,
);

const COND = "        if: steps.sbt-selftest.outputs.run != 'false'\n";
one(
  "condition that skips on a missing answer: fails",
  swap(COND, "        if: steps.sbt-selftest.outputs.run == 'true'\n"),
  /condition must be/,
);
one("condition removed: fails", swap(COND, ""), /condition must be/);
one(
  "condition on the event: fails",
  swap(COND, "        if: github.event_name == 'pull_request'\n"),
  /condition must be/,
);
one(
  "step removed: fails",
  swap(
    `      - name: Selftest sbt hang diagnostics\n${COND}        timeout-minutes: 2\n        run: time npm run selftest:ci-sbt\n`,
    "",
  ),
  /found 0/,
);
one(
  "step moved to a job a reused main run skips: fails",
  swap(
    "      - name: Compile and test\n",
    "      - name: Selftest sbt hang diagnostics\n        run: time npm run selftest:ci-sbt\n      - name: Compile and test\n",
  ),
  /found 2/,
);
const stepBlock = `      - name: Selftest sbt hang diagnostics\n${COND}        timeout-minutes: 2\n        run: time npm run selftest:ci-sbt\n`;
const movedProblems = checkText(
  swap(
    "      - name: Compile and test\n",
    `${stepBlock}      - name: Compile and test\n`,
    swap(stepBlock, ""),
  ),
);
rec(
  "step only in `backend`: fails naming the job",
  movedProblems.some((p) => p.startsWith("backend: the selftest sits in a job a reused main run")),
  movedProblems.join("; "),
);
one(
  "job given a condition: fails",
  swap(
    "  backend-compile:\n    runs-on: ubuntu-latest\n",
    "  backend-compile:\n    runs-on: ubuntu-latest\n    if: github.event_name == 'pull_request'\n",
  ),
  /job has a condition/,
);
one(
  "failure swallowed: fails",
  swap(COND, `${COND}        continue-on-error: true\n`),
  /must fail the job/,
);
one("decision step renamed: fails", swap("id: sbt-selftest\n", "id: other\n"), /must come first/);
one(
  "shallow checkout: fails",
  swap("          fetch-depth: 2\n", "          fetch-depth: 1\n"),
  /fetch-depth: 2/,
);
rec("no backend job: fails", checkText("jobs:\n  other:\n    steps: []\n").length === 1);
one("unparseable: fails", "jobs: [\n", /not parseable/);

if (failed) {
  process.stdout.write(`${failed} check(s) failed\n`);
  process.exit(1);
}
process.stdout.write("all check-ci-backend-selftest-leg checks passed\n");
