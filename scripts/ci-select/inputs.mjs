// What `select` reads: the repository tree, the changed files of a pull request's merge commit, and the pull request's
// labels and description, read live so that "Re-run all jobs" sees a new one. Node built-ins only.
import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync, realpathSync, statSync } from "node:fs";
import { basename, join, posix, sep } from "node:path";
import { gitChildEnv } from "../lib/git-child-env.mjs";
import { parseWeights } from "../e2e-shard/partition.mjs";
import { AREAS_FILE, parseAreas, WEIGHTS_FILE } from "./areas.mjs";

const CONFIG = "playwright.config.ts";

/** A settings file that may hold secrets, by its name: `.env`, `.env.*`, `*.env`. An `.example` one is not. */
export const isEnvFile = (path) => {
  const name = basename(path);
  return !name.endsWith(".example") && /^\.env(\..*)?$|\.env$/.test(name);
};

/**
 * The real file to open for a browser-test name, or a throw. Both the name and where its symlinks lead must stay in
 * the real e2e/ folder (the Playwright config is only itself), and neither may be a settings file.
 */
function browserTestFile(root, path) {
  const refuse = (why) => new Error(`refusing to read ${path}: ${why}`);
  const name = posix.normalize(path);
  if (name !== CONFIG && !name.startsWith("e2e/")) throw refuse("not a browser-test file");
  const real = realpathSync(join(root, name));
  const inside =
    name === CONFIG
      ? real === join(realpathSync(root), CONFIG)
      : real.startsWith(join(realpathSync(root), "e2e") + sep);
  if (!inside) throw refuse("it leads out of e2e/");
  if (isEnvFile(name) || isEnvFile(real)) throw refuse("a settings file");
  return real;
}

/** {files, exists, read} over the checkout: `files` lists e2e/ and the Playwright config. */
export function workingTree(root) {
  // A symlink's entry is not a directory, so no linked folder is ever walked into.
  const walk = (dir) =>
    readdirSync(join(root, dir), { withFileTypes: true }).flatMap((entry) => {
      const path = `${dir}/${entry.name}`;
      if (entry.name === "node_modules") return [];
      return entry.isDirectory() ? walk(path) : [path];
    });
  return {
    files: [...walk("e2e"), CONFIG],
    exists: (path) => statSync(join(root, path), { throwIfNoEntry: false })?.isFile() === true,
    read: (path) => readFileSync(browserTestFile(root, path), "utf8"),
  };
}

export function browserTables(tree) {
  return {
    areas: parseAreas(tree.read(AREAS_FILE)),
    weights: parseWeights(tree.read(WEIGHTS_FILE)),
  };
}

const git = (cwd, args) =>
  execFileSync("git", args, {
    cwd,
    env: gitChildEnv(),
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
    maxBuffer: 64 * 1024 * 1024,
  });

/**
 * The files of the merge commit HEAD against its first parent (the base). Renames are two files (`--no-renames`), so
 * both names count. Needs `fetch-depth: 2`. Git does not cut the list.
 */
export function changedFiles(cwd) {
  const parents = git(cwd, ["rev-list", "--parents", "-n", "1", "HEAD"]).trim().split(" ");
  if (parents.length !== 3)
    throw new Error("HEAD is not the pull request's merge commit (two parents are needed)");
  const files = git(cwd, ["diff", "--no-renames", "--name-only", "-z", "HEAD^1", "HEAD"])
    .split("\0")
    .filter(Boolean);
  if (files.length === 0) throw new Error("the list of changed files is empty");
  return files;
}

/** {labels, body} of the pull request. `client.get` retries; a failure after that throws. */
export async function pullRequest(client, number) {
  if (!/^\d+$/.test(number ?? "")) throw new Error("no pull request number");
  const record = await client.get(`pulls/${number}`);
  if (String(record?.number) !== number || !Array.isArray(record.labels))
    throw new Error("the pull request's record is unreadable: re-run the job");
  return { labels: record.labels.map((l) => String(l.name)), body: record.body ?? "" };
}
