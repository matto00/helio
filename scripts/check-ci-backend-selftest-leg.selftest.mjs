#!/usr/bin/env node
// Selftest for scripts/check-ci-backend-selftest-leg.mjs: passes on the real ci.yml, and fails (naming both values)
// on mutated copies (leg list extended, max-parallel or condition changed, step or matrix removed).
// The numbers come from the workflow, so a change of the leg count needs no edit here.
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

const fromBackendJob = (pattern) => {
  const found = pattern.exec(real.split(/^ {2}backend:\s*$/m)[1] ?? "");
  if (!found) throw new Error(`selftest: the ci.yml backend job has no match for ${pattern}`);
  return found[1];
};
const list = fromBackendJob(/^\s*shard: \[([^\]]*)\]/m);
const ids = list.split(",").map(Number);
const legs = ids.length;
const last = Math.max(...ids);
const parallel = Number(fromBackendJob(/^\s*max-parallel: (\d+)/m));

const swap = (from, to) => {
  if (!real.includes(from)) throw new Error(`selftest anchor missing in ci.yml: ${from}`);
  return real.replace(from, to);
};
// The first occurrence of each anchor in the file belongs to the backend job.
const matrix = `shard: [${list}]`;
const maxParallel = `      max-parallel: ${parallel}\n`;
const condition = `if: matrix.shard == ${last}\n        run: time npm run selftest:ci-sbt`;

const extended = checkText(swap(matrix, `shard: [${list}, ${last + 1}]`));
rec(
  "leg list extended: fails for the selftest leg and for max-parallel",
  extended.length === 2 &&
    extended.some((p) => p.includes(`leg ${last} but`) && p.includes(`is ${last + 1}`)) &&
    extended.some(
      (p) => p.includes(`\`max-parallel\` is ${parallel}`) && p.includes(`${legs + 1} legs`),
    ),
  extended.join("; "),
);
const throttled = checkText(swap(maxParallel, `      max-parallel: ${legs - 1}\n`));
rec(
  "max-parallel differs from the leg count: fails naming both values",
  throttled.length === 1 &&
    throttled[0].includes(`\`max-parallel\` is ${legs - 1}`) &&
    throttled[0].includes(`${legs} legs`),
  throttled.join("; "),
);
const unthrottled = checkText(swap(maxParallel, ""));
rec("max-parallel absent: passes", unthrottled.length === 0, unthrottled.join("; "));
const moved = checkText(
  swap(condition, condition.replace(`matrix.shard == ${last}`, "matrix.shard == 0")),
);
rec(
  "condition changed: fails naming both values",
  moved.length === 1 && moved[0].includes("leg 0 but") && moved[0].includes(`is ${last}`),
  moved.join("; "),
);
const noCond = checkText(swap(condition, "run: time npm run selftest:ci-sbt"));
rec(
  "condition removed: fails",
  noCond.length === 1 && /no `if:/.test(noCond[0]),
  noCond.join("; "),
);
const noStep = checkText(swap("Selftest sbt hang diagnostics (last leg)", "Renamed step"));
rec(
  "step missing: fails",
  noStep.length === 1 && /no `Selftest/.test(noStep[0]),
  noStep.join("; "),
);
const noMatrix = checkText(swap(matrix, "shard: ${{ fromJSON(inputs.x) }}"));
rec(
  "matrix not a literal list: fails",
  noMatrix.length === 1 && /no `shard/.test(noMatrix[0]),
  noMatrix.join("; "),
);
rec("no backend job: fails", checkText("jobs:\n  other:\n    steps: []\n").length === 1);

if (failed) {
  process.stdout.write(`${failed} check(s) failed\n`);
  process.exit(1);
}
process.stdout.write("all check-ci-backend-selftest-leg checks passed\n");
