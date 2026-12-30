// Keeps the path map true (D3): every string literal in a jest or Scala test that names an existing file or directory
// must map to the suite of that test. Pure apart from `repoTree`. A path put together from pieces is not seen.
import { execFileSync } from "node:child_process";
import { readFileSync, realpathSync } from "node:fs";
import { join, posix } from "node:path";
import { fileURLToPath } from "node:url";
import { isEnvFile } from "../ci-select/inputs.mjs";
import { gitChildEnv } from "../lib/git-child-env.mjs";

export const ROOT = fileURLToPath(new URL("../../", import.meta.url));

export function repoTree(root = ROOT) {
  const tracked = execFileSync("git", ["ls-files", "-z"], {
    cwd: root,
    env: gitChildEnv(),
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  })
    .split("\0")
    .filter(Boolean);
  const listed = new Set(tracked);
  // Only the test files that are scanned, from git's list, and never through a link or a settings file name. A path a
  // test names is only looked up in that list, never opened.
  const read = (path) => {
    const file = join(root, path);
    if (
      !listed.has(path) ||
      !testSuiteOf(path) ||
      isEnvFile(path) ||
      realpathSync(file) !== join(realpathSync(root), path)
    )
      throw new Error(`refusing to read ${path}: not a tracked test file`);
    return readFileSync(file, "utf8");
  };
  return { tracked, read };
}

// Literals that name a file a test only mentions and does not read: [test file, path, why].
export const MENTIONED_ONLY = [
  [
    "frontend/src/features/sources/ui/forms/SqlTab.test.tsx",
    "docs/sql-source-roles.md",
    "a UI hint names the page; the test compares the text",
  ],
  ["scripts/type-check-coverage.test.js", "openspec", "a prefix it leaves out of a file list"],
];

const JEST_TEST =
  /^(frontend|helio-mcp|scripts)\/.*(\.(test|spec)\.[cm]?[jt]sx?$|\/(test|testing|__tests__)\/.*\.[cm]?[jt]sx?$)/;
const SCALA_TEST = /^backend\/src\/test\/.*\.scala$/;

export const testSuiteOf = (path) =>
  SCALA_TEST.test(path) ? "backend" : JEST_TEST.test(path) ? "frontend" : null;

const LITERAL = /(["'`])((?:\\.|(?!\1)[^\\\n])*)\1/g;
// A path quoted in a comment line is not read.
const COMMENT_LINE = /^\s*(\/\/|\/\*|\*).*$/gm;

/** The paths a literal may name: from the test's folder, the repository root and the suite's working folder. */
function candidates(literal, testPath) {
  const interpolated = literal.search(/\$\{|\$[A-Za-z_]/);
  const text =
    interpolated < 0 ? literal : literal.slice(0, literal.lastIndexOf("/", interpolated));
  if (!text.includes("/") || !/^[\w.@/-]+$/.test(text) || text.startsWith("/")) return [];
  const bases = [posix.dirname(testPath), "", testPath.split("/")[0]];
  return bases
    .map((base) => posix.normalize(posix.join(base, text)).replace(/\/$/, ""))
    .filter((p) => p !== "." && !p.startsWith(".."));
}

/**
 * `tree` is {tracked, read}; `suitesFor` the map under test. Returns one line per literal whose target does not map to
 * the suite of the test that names it.
 */
export function driftProblems(tree, suitesFor, mentioned = MENTIONED_ONLY) {
  const files = new Set(tree.tracked);
  const dirs = new Map();
  for (const file of tree.tracked) {
    const parts = file.split("/");
    for (let i = 1; i < parts.length; i += 1) {
      const dir = parts.slice(0, i).join("/");
      if (!dirs.has(dir)) dirs.set(dir, []);
      dirs.get(dir).push(file);
    }
  }
  const problems = new Set();
  for (const test of tree.tracked) {
    const suite = testSuiteOf(test);
    if (!suite) continue;
    for (const [, , literal] of tree.read(test).replace(COMMENT_LINE, "").matchAll(LITERAL)) {
      const named = candidates(literal, test).find((p) => files.has(p) || dirs.has(p));
      if (named === undefined) continue;
      if (mentioned.some(([t, p]) => t === test && p === named)) continue;
      const missed = (files.has(named) ? [named] : dirs.get(named)).find(
        (file) => !suitesFor(file).includes(suite),
      );
      if (missed !== undefined)
        problems.add(`${test} names ${named}: ${missed} does not add the ${suite} suite`);
    }
  }
  return [...problems];
}
