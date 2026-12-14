#!/usr/bin/env node
// HEL-2124: a guard spec must not wait on `html[data-theme]` with a fixed window after a plain navigation. The default
// 5 s `data-theme` window is really spent on app boot (HEL-2111), so a guard navigates with `gotoAndAwaitAppBoot`
// (e2e/support/appBootWait.ts), after which the assertion covers only the theme.
//
// Scope: every .ts/.mts/.js/.mjs file under e2e/ whose repo-relative path contains "guard" (case-insensitive). The scope
// is path-based and imports are NOT followed: a data-theme assertion wrapped in a support file whose path lacks "guard"
// and called after a plain goto is a known blind spot. e2e/support/appBootWait.ts is never scanned (EXEMPT).
//
// Rule, on comment-stripped source: for each data-theme wait (a `toHaveAttribute`/`waitForSelector`/`waitForFunction`
// call that mentions `data-theme` or `dataset.theme`, or a `[data-theme` selector), the nearest preceding navigation in
// the same file (`.goto(`, `.reload(`, `.goBack(`, `.goForward(` or `gotoAndAwaitAppBoot(`) must be
// `gotoAndAwaitAppBoot(`. A wait with no navigation before it is not flagged. A wait call carrying an explicit
// `timeout:` is a violation whatever precedes it (a longer fixed window is the workaround HEL-2111 rejected).
// A reviewed line can carry `// e2e-guard-boot-wait: reviewed — <reason>`.
// Usage: node scripts/check-e2e-guard-boot-wait.mjs [targetRoot]

import { readdirSync, readFileSync, realpathSync, statSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { stripComments } from "./check-e2e-evidence-paths.mjs";

const EXTENSIONS = [".ts", ".mts", ".js", ".mjs"];
const REVIEWED_RE = /\/\/\s*e2e-guard-boot-wait:\s*reviewed\s*—/;
const EXEMPT = new Set(["e2e/support/appBootWait.ts"]);
const THEME_RE = /data-theme|dataset\.theme/g;
const WAIT_CALL_RE = /\b(?:toHaveAttribute|waitForSelector|waitForFunction)\s*\(/g;
const NAV_RE = /\.(goto|reload|goBack|goForward)\s*\(|\b(gotoAndAwaitAppBoot)\s*\(/g;

export function isGuardFile(rel) {
  const norm = rel.split("\\").join("/");
  return (
    norm.startsWith("e2e/") &&
    EXTENSIONS.some((e) => norm.endsWith(e)) &&
    norm.toLowerCase().includes("guard") &&
    !EXEMPT.has(norm)
  );
}

function callEnd(text, openIdx) {
  let depth = 0;
  for (let i = openIdx; i < text.length; i++) {
    if (text[i] === "(") depth++;
    else if (text[i] === ")" && --depth === 0) return i;
  }
  return text.length;
}

export function scanSource(rel, raw) {
  if (!isGuardFile(rel)) return { violations: [], waits: 0 };
  const rawLines = raw.split("\n");
  const text = stripComments(raw);
  const lineOf = (idx) => text.slice(0, idx).split("\n").length;
  const calls = [...text.matchAll(WAIT_CALL_RE)].map((m) => {
    const open = m.index + m[0].length - 1;
    return { start: m.index, end: callEnd(text, open) };
  });
  const navs = [...text.matchAll(NAV_RE)].map((m) => ({
    idx: m.index,
    helper: Boolean(m[2]),
    name: m[1] ?? m[2],
  }));
  const violations = [];
  let waits = 0;
  const seen = new Set();
  for (const m of text.matchAll(THEME_RE)) {
    const call = calls.find((c) => c.start < m.index && m.index < c.end);
    const selector = text[m.index - 1] === "[";
    if (!call && !selector) continue;
    const line = lineOf(m.index);
    if (seen.has(line)) continue;
    seen.add(line);
    waits++;
    if (REVIEWED_RE.test(rawLines[line - 1] ?? "")) continue;
    if (call && /\btimeout\s*:/.test(text.slice(call.start, call.end))) {
      violations.push(
        `${rel}:${line}: waits on data-theme with an explicit fixed timeout; navigate with gotoAndAwaitAppBoot (e2e/support/appBootWait.ts) and keep the default window`,
      );
      continue;
    }
    const prior = navs.filter((n) => n.idx < m.index).at(-1);
    if (prior && !prior.helper) {
      violations.push(
        `${rel}:${line}: waits on data-theme after a plain ${prior.name} at line ${lineOf(prior.idx)}; navigate with gotoAndAwaitAppBoot (e2e/support/appBootWait.ts) so the window covers the theme, not app boot`,
      );
    }
  }
  return { violations, waits };
}

export function checkSource(rel, raw) {
  return scanSource(rel, raw).violations;
}

function walk(dir, out) {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    if (statSync(full).isDirectory()) {
      if (entry !== "node_modules") walk(full, out);
    } else if (EXTENSIONS.some((e) => entry.endsWith(e))) out.push(full);
  }
}

export function checkTree(root) {
  const files = [];
  try {
    walk(join(root, "e2e"), files);
  } catch (e) {
    if (e.code !== "ENOENT") throw e;
  }
  const violations = [];
  let guardFiles = 0;
  let waits = 0;
  for (const abs of files) {
    const rel = relative(root, abs);
    if (!isGuardFile(rel)) continue;
    guardFiles++;
    const r = scanSource(rel, readFileSync(abs, "utf8"));
    violations.push(...r.violations);
    waits += r.waits;
  }
  return { violations, guardFiles, waits };
}

function main() {
  const root = process.argv[2]
    ? resolve(process.argv[2])
    : join(dirname(fileURLToPath(import.meta.url)), "..");
  const { violations, guardFiles, waits } = checkTree(root);
  if (violations.length) {
    process.stderr.write(
      `E2E guard boot-wait check failed — ${violations.length} violation(s):\n\n`,
    );
    for (const v of violations) process.stderr.write(`  ${v}\n`);
    process.stderr.write(
      "\nNavigate with gotoAndAwaitAppBoot(page, url) from e2e/support/appBootWait.ts before asserting data-theme, " +
        "or mark a reviewed line with `// e2e-guard-boot-wait: reviewed — <reason>`.\n",
    );
    process.exit(1);
  }
  process.stdout.write(
    `E2E guard boot-wait check: clean (${guardFiles} guard files, ${waits} data-theme waits scanned)\n`,
  );
}

const entryArg = process.argv[1];
if (entryArg && import.meta.url === pathToFileURL(realpathSync(entryArg)).href) {
  main();
}
