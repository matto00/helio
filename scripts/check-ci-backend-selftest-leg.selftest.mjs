#!/usr/bin/env node
// Selftest for scripts/check-ci-backend-selftest-leg.mjs: passes on the real ci.yml, and fails (naming both values)
// on mutated copies (leg list extended, max-parallel or condition changed, step or matrix removed).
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

const swap = (from, to) => {
  if (!real.includes(from)) throw new Error(`selftest anchor missing in ci.yml: ${from}`);
  return real.replace(from, to);
};
// The first `shard: [0, 1, 2, 3, 4]` and `max-parallel: 5` in the file belong to the backend job.
const extended = checkText(swap("shard: [0, 1, 2, 3, 4]", "shard: [0, 1, 2, 3, 4, 5]"));
rec(
  "leg list extended: fails for the selftest leg and for max-parallel",
  extended.length === 2 &&
    extended.some((p) => p.includes("leg 4") && p.includes("is 5")) &&
    extended.some((p) => p.includes("`max-parallel` is 5") && p.includes("6 legs")),
  extended.join("; "),
);
const throttled = checkText(swap("max-parallel: 5\n", "max-parallel: 4\n"));
rec(
  "max-parallel differs from the leg count: fails naming both values",
  throttled.length === 1 &&
    throttled[0].includes("`max-parallel` is 4") &&
    throttled[0].includes("5 legs"),
  throttled.join("; "),
);
const unthrottled = checkText(swap("      max-parallel: 5\n", ""));
rec("max-parallel absent: passes", unthrottled.length === 0, unthrottled.join("; "));
const moved = checkText(
  swap(
    "if: matrix.shard == 4\n        run: time npm run selftest:ci-sbt",
    "if: matrix.shard == 0\n        run: time npm run selftest:ci-sbt",
  ),
);
rec(
  "condition changed: fails naming both values",
  moved.length === 1 && moved[0].includes("leg 0") && moved[0].includes("is 4"),
  moved.join("; "),
);
const noCond = checkText(
  swap(
    "if: matrix.shard == 4\n        run: time npm run selftest:ci-sbt",
    "run: time npm run selftest:ci-sbt",
  ),
);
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
const noMatrix = checkText(swap("shard: [0, 1, 2, 3, 4]", "shard: ${{ fromJSON(inputs.x) }}"));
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
