// Who loads whom among the browser-test files, read from the text: no package is imported. It over-reads (any quoted
// name of an existing file is an edge), which can only run more tests. Paths are repository-relative.
import { posix } from "node:path";

export const CONFIG = "playwright.config.ts";
const EXTENSIONS = ["", ".ts", ".mjs", ".cjs", ".js", "/index.ts"];
const COMMENT_LINE = /^\s*(\/\/|\/\*|\*).*$/gm;
const QUOTED = /["'`]((?:\.{1,2}\/)?[\w@./-]+)["'`]/g;
// A file named inside a longer string, such as a command.
const IN_COMMAND = /(?<![\w./-])e2e\/[\w./-]+\.\w+/g;

export const code = (text) => text.replace(COMMENT_LINE, "");

function resolve(from, name, tree) {
  const relative = name.startsWith(".");
  if (!relative && !name.includes("/") && !name.includes(".")) return undefined;
  const bases = relative ? [posix.dirname(from)] : ["", posix.dirname(from)];
  for (const base of bases) {
    const path = posix.normalize(posix.join(base, name));
    // Only browser-test files are edges: a helper may name a settings file elsewhere, which must never be opened.
    const found = EXTENSIONS.map((e) => path + e).find(
      (p) => p.startsWith("e2e/") && tree.exists(p),
    );
    if (found !== undefined) return found;
  }
  return undefined;
}

const built = new WeakMap();

/** The graph of one tree, kept: a tree's files do not change while it is in use. */
export function buildGraph(tree) {
  if (!built.has(tree)) built.set(tree, readGraph(tree));
  return built.get(tree);
}

function readGraph(tree) {
  const imports = new Map();
  for (const file of tree.files) {
    if (file !== CONFIG && !/^e2e\/.*\.(ts|mjs|cjs|js)$/.test(file)) continue;
    const text = code(tree.read(file));
    const names = [
      ...Array.from(text.matchAll(QUOTED), (m) => m[1]),
      ...(text.match(IN_COMMAND) ?? []),
    ];
    const targets = names.map((name) => resolve(file, name, tree));
    imports.set(file, new Set(targets.filter((t) => t !== undefined && t !== file)));
  }
  const importers = new Map();
  for (const [from, targets] of imports) {
    for (const to of targets) {
      if (!importers.has(to)) importers.set(to, new Set());
      importers.get(to).add(from);
    }
  }
  return { imports, importers };
}

/** Every file reachable from `start` along `edges`, `start` itself not included unless reached. */
export function reach(edges, start) {
  const seen = new Set();
  const queue = [start];
  while (queue.length > 0) {
    for (const next of edges.get(queue.pop()) ?? []) {
      if (seen.has(next)) continue;
      seen.add(next);
      queue.push(next);
    }
  }
  return seen;
}
