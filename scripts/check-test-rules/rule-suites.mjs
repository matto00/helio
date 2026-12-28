// Rule 1, for a new browser spec that only calls a shared suite: no test is read in it, so it needs a labelled
// `describe` around the call (design D5).
import ts from "typescript";

import { hasTestName } from "./kinds.mjs";
import { significantLines } from "./similar.mjs";

/** Everything a file runs: its statements but the imports. */
const statements = (file) =>
  file.source.statements.filter((statement) => !ts.isImportDeclaration(statement));

const bodyLines = (file) =>
  statements(file).flatMap((statement) => significantLines(statement.getText()));

/** `{ callee, entries }` for a file made of suite calls only, else null. `entries` are the items of its list arguments. */
function suiteCalls(file) {
  const calls = statements(file).map((statement) => statement.expression);
  if (!calls.every((call) => call && ts.isCallExpression(call))) return null;
  return calls.map((call) => ({
    callee: call.expression.getText(),
    entries: call.arguments
      .filter(ts.isArrayLiteralExpression)
      .flatMap((list) => list.elements.map((item) => item.getText())),
  }));
}

const counted = (items) =>
  items.reduce((count, item) => count.set(item, (count.get(item) ?? 0) + 1), new Map());

/**
 * For the browser files this change touches: what their base held, what left each of them (with how often), and what
 * they took in.
 */
function touched({ base, head, changes }, itemsOf) {
  const before = new Set();
  const left = new Map();
  const gained = new Map();
  for (const { basePath, headPath } of changes) {
    const old = base.get(basePath);
    if (old?.kind !== "browser" || !old.source) continue;
    const now = counted(head.get(headPath)?.source ? itemsOf(head.get(headPath)) : []);
    const had = counted(itemsOf(old));
    for (const [item, count] of had) {
      before.add(item);
      const gone = count - (now.get(item) ?? 0);
      if (gone > 0) left.set(item, (left.get(item) ?? 0) + gone);
    }
    for (const [item, count] of now) {
      const more = count - (had.get(item) ?? 0);
      if (more > 0) gained.set(item, (gained.get(item) ?? 0) + more);
    }
  }
  return { before, left, gained };
}

/**
 * Moved or split by lines: every line of it was in a touched file, and at least one of them left that file. A copy beside
 * an unchanged original, or a call with another argument, is new.
 */
function movedLines(file, files) {
  const { before, left } = touched(files, bodyLines);
  const lines = bodyLines(file);
  return lines.every((line) => before.has(line)) && lines.some((line) => left.has(line));
}

const callsOf = (file) => suiteCalls(file) ?? [];

/** `callee entry` for every list entry of every call. */
const entryKeys = (calls) =>
  calls.flatMap(({ callee, entries }) => entries.map((entry) => `${callee} ${entry}`));

/** The suites touched files call, and for each entry how often it left one and was not taken into another. */
function entryBudget(files) {
  const { before } = touched(files, (file) => callsOf(file).map((call) => call.callee));
  const { left, gained } = touched(files, (file) => entryKeys(callsOf(file)));
  const spare = new Map([...left].map(([key, count]) => [key, count - (gained.get(key) ?? 0)]));
  return { callees: before, spare };
}

/** Uses up one entry that left for each of `keys`, or none and false when there aren't enough. */
function take(keys, spare) {
  if (![...counted(keys)].every(([key, count]) => (spare.get(key) ?? 0) >= count)) return false;
  keys.forEach((key) => spare.set(key, spare.get(key) - 1));
  return true;
}

/**
 * Split off by list: it calls suites that touched files call, with only list entries that left those files. Each entry
 * that left excuses one new entry, so a file that is let through uses its entries up.
 */
function movedEntries(file, { callees, spare }) {
  const calls = suiteCalls(file);
  if (!calls?.every(({ callee, entries }) => callees.has(callee) && entries.length > 0))
    return false;
  return take(entryKeys(calls), spare);
}

export function checkSuites(files, labels) {
  const unlabelled = files.changes
    .filter((c) => !c.basePath && hasTestName(c.headPath))
    .map((c) => files.head.get(c.headPath))
    .filter((file) => file.kind === "browser" && file.tests.length === 0)
    .filter((file) => !file.describeTags.some((tag) => labels.includes(tag)));
  const budget = entryBudget(files);
  // A file moved line for line is let through first. It too needs an entry that left for each entry it lists: the lines
  // of a list over several lines look the same in two new files.
  const moved = new Set(
    unlabelled.filter(
      (file) => movedLines(file, files) && take(entryKeys(callsOf(file)), budget.spare),
    ),
  );
  return unlabelled
    .filter((file) => !moved.has(file) && !movedEntries(file, budget))
    .map((file) => ({
      rule: "label",
      file: file.path,
      message:
        `${file.path}: a new browser spec in which no test is read (a call to a shared suite?). Say why it needs a ` +
        `browser: test.describe("...", { tag: "${labels[0]}" }, () => { ... }), one of: ${labels.join(", ")}`,
    }));
}
