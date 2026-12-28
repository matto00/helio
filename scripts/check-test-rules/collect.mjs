// Reads every changed test file at base and at head.
import { Unreadable } from "./git.mjs";
import { hasTestName, kindOf } from "./kinds.mjs";
import { readScalaTests } from "./scala-tests.mjs";
import { parseSource } from "./ts-source.mjs";
import { readTsTests } from "./ts-tests.mjs";

export const WHOLE_FILE = "(whole file)";

export function readFile(path, text) {
  const kind = kindOf(path);
  if (kind === "backend") return { path, kind, tests: readScalaTests(path, text) };
  const source = parseSource(path, text);
  return { path, kind, source, ...readTsTests(source) };
}

export function readHeadFile(path, text) {
  try {
    return readFile(path, text);
  } catch (error) {
    if (!(error instanceof Unreadable)) throw error;
    throw new Unreadable(error.rule, `${error.message} (the head side, your change): fix the file`);
  }
}

/** A base file can't be fixed by the change, so it is read as one in which no test is recognised. */
function readBaseFile(path, text, notes) {
  try {
    return readFile(path, text);
  } catch (error) {
    if (!(error instanceof Unreadable)) throw error;
    notes.push(
      `WARNING: ${error.message} (the base side, before your change). It is read as holding no test: ` +
        `its tests at head count as new, and a removal in it isn't seen`,
    );
    return { path, kind: kindOf(path), tests: [], unreadable: true };
  }
}

/**
 * `{ base, head, changes, notes }`: the changed test files by path. A test file that is deleted, or renamed to a name
 * that holds no tests, and in which no test is recognised, holds one test titled `(whole file)`.
 */
export function collectFiles(trees) {
  const changes = trees.changes.filter((c) => kindOf(c.basePath) || kindOf(c.headPath));
  const notes = [];
  const side = (key, texts, read) => {
    const paths = changes.map((c) => c[key]).filter((p) => kindOf(p));
    const found = texts(paths);
    return new Map(paths.map((p) => [p, read(p, found.get(p), notes)]));
  };
  const base = side("basePath", trees.readBase, readBaseFile);
  const head = side("headPath", trees.readHead, readHeadFile);
  for (const { basePath, headPath } of changes) {
    const before = base.get(basePath);
    const after = head.get(headPath);
    if (basePath && after && after.tests.length === 0 && hasTestName(headPath)) {
      notes.push(
        `${headPath}: no test recognised in this changed file, so neither a new nor a removed test in it is seen`,
      );
    }
    if (before && before.tests.length === 0 && hasTestName(basePath)) {
      const moved = after && hasTestName(headPath);
      if (!moved) before.tests.push({ title: WHOLE_FILE, body: null, line: 1, tags: [] });
    }
  }
  return { base, head, changes, notes };
}
