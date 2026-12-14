#!/usr/bin/env node
// Self-test for scripts/check-e2e-guard-boot-wait.mjs (HEL-2124): each plain-navigation / fixed-window shape is red,
// the helper shape and the helper file itself are green, the real focus-presence-guard mutated back is red, and the
// repository tree is clean with a non-zero scanned count.

import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { checkSource } from "./check-e2e-guard-boot-wait.mjs";

const script = join(dirname(fileURLToPath(import.meta.url)), "check-e2e-guard-boot-wait.mjs");
const repoRoot = join(dirname(script), "..");
const GUARD = "e2e/fixture-guard.spec.ts";
const THEME = 'await expect(page.locator("html")).toHaveAttribute("data-theme", theme);';
let failed = 0;

function record(name, ok, detail) {
  if (ok) console.log(`  PASS  ${name}`);
  else {
    failed++;
    process.stderr.write(`FAIL: ${name}${detail ? ` — ${detail}` : ""}\n`);
  }
}
const red = (name, src, line, rel = GUARD) => {
  const v = checkSource(rel, src);
  record(`red: ${name}`, v.length === 1 && v[0].startsWith(`${rel}:${line}:`), JSON.stringify(v));
};
const green = (name, src, rel = GUARD) => {
  const v = checkSource(rel, src);
  record(`green: ${name}`, v.length === 0, JSON.stringify(v));
};

red("plain goto then data-theme", `await page.goto(route);\n${THEME}\n`, 2);
red(
  "helper, then plain goto, then data-theme",
  `await gotoAndAwaitAppBoot(page, a);\nawait page.goto(route);\n${THEME}\n`,
  3,
);
red("reload then data-theme", `await page.reload();\n${THEME}\n`, 2);
red(
  "explicit timeout after the helper (multi-line call)",
  `await gotoAndAwaitAppBoot(page, route);\nawait expect(page.locator("html")).toHaveAttribute(\n  "data-theme",\n  theme,\n  { timeout: 15000 },\n);\n`,
  3,
);
red(
  "selector form after plain goto",
  'await page.goto(r);\nawait page.waitForSelector("html[data-theme=dark]");\n',
  2,
);
green("helper then data-theme", `await gotoAndAwaitAppBoot(page, route);\n${THEME}\n`);
green(
  "plain goto then helper then data-theme (nearest wins)",
  `await page.goto(a);\nawait gotoAndAwaitAppBoot(page, b);\n${THEME}\n`,
);
green(
  "data-theme only in a comment",
  `await page.goto(route);\n// toHaveAttribute("data-theme", t)\n`,
);
green(
  "reviewed marker",
  `await page.goto(route);\n${THEME} // e2e-guard-boot-wait: reviewed — fixture\n`,
);
green("data-theme wait with no navigation before it", `${THEME}\n`);
green(
  "plain-goto source under a non-guard path is not scanned",
  `await page.goto(route);\n${THEME}\n`,
  "e2e/other.spec.ts",
);
green(
  "the real helper file under its real path",
  readFileSync(join(repoRoot, "e2e/support/appBootWait.ts"), "utf8"),
  "e2e/support/appBootWait.ts",
);

const spec = readFileSync(join(repoRoot, "e2e/focus-presence-guard.spec.ts"), "utf8");
const lines = spec.split("\n");
const themeLine = lines.findIndex((l) => l.includes('toHaveAttribute("data-theme"')) + 1;
const navIdx = lines
  .slice(0, themeLine - 1)
  .findLastIndex((l) => /gotoAndAwaitAppBoot\(page, route\)|page\.goto\(route\)/.test(l));
const mutated = [...lines];
mutated[navIdx] = mutated[navIdx].replace(/gotoAndAwaitAppBoot\(page, route\)/, "page.goto(route)");
record(
  "real focus-presence-guard has a theme assertion and a route navigation",
  themeLine > 0 && navIdx >= 0,
);
red(
  "real focus-presence-guard with the theme navigation mutated to page.goto",
  mutated.join("\n"),
  themeLine,
  "e2e/focus-presence-guard.spec.ts",
);

const real = spawnSync("node", [script, repoRoot], { encoding: "utf8" });
const count = /\((\d+) guard files, (\d+) data-theme waits/.exec(real.stdout);
record("real tree is clean", real.status === 0, real.stderr);
record(
  "real tree scans a non-zero number of guard files and waits",
  Boolean(count) && +count[1] > 0 && +count[2] > 0,
  real.stdout,
);

if (failed) {
  process.stderr.write(`${failed} case(s) failed\n`);
  process.exit(1);
}
console.log("e2e guard boot-wait selftest: all cases passed");
