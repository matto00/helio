// The loops over themes or sizes of one browser file, each paired with what it applies to (design D7).
import ts from "typescript";

import { isFunction, lineOf, squash, unwrap, walk } from "./ts-source.mjs";
import { callKind } from "./ts-tests.mjs";

const THEME_VALUES = new Set(["light", "dark"]);
const SIZE_WORDS = new Set(["viewport", "width", "breakpoint", "size", "vp"]);

/** `ALIGNMENT_CASES` and `vpWidths` as lower-case words, plurals made singular. */
const words = (name) =>
  name
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .split(/[^A-Za-z]+/)
    .map((w) => w.toLowerCase().replace(/s$/, ""));

function constLists(source) {
  const lists = new Map();
  walk(source, (node) => {
    if (!ts.isVariableDeclaration(node) || !ts.isIdentifier(node.name)) return;
    const value = unwrap(node.initializer);
    if (value && (ts.isArrayLiteralExpression(value) || ts.isObjectLiteralExpression(value))) {
      if (!lists.has(node.name.text)) lists.set(node.name.text, value);
    }
  });
  return lists;
}

/** Names, strings and numbers of the loop's variable and list, following `const` lists of the same file. */
function facts(nodes, lists) {
  const found = { names: [], strings: new Set(), numbers: new Set(), entries: new Set() };
  const seen = new Set();
  const visit = (node) => {
    if (isFunction(node)) return;
    if (ts.isPropertyAccessExpression(node)) {
      visit(node.expression);
      if (node.name.text !== "size") found.names.push(node.name.text);
      return;
    }
    if (ts.isIdentifier(node)) {
      found.names.push(node.text);
      const list = lists.get(node.text);
      if (list && !seen.has(node.text)) {
        seen.add(node.text);
        if (ts.isArrayLiteralExpression(list)) {
          for (const item of list.elements) found.entries.add(squash(item.getText()));
        }
        visit(list);
      }
    }
    if (ts.isStringLiteralLike(node)) found.strings.add(node.text);
    if (ts.isNumericLiteral(node)) found.numbers.add(Number(node.text));
    ts.forEachChild(node, visit);
  };
  nodes.filter(Boolean).forEach(visit);
  return found;
}

/** A literal list, written here or held in a `const`, with one entry is not a loop over anything. */
function singleEntry(list, lists) {
  let node = unwrap(list);
  if (node && ts.isIdentifier(node)) node = lists.get(node.text);
  if (!node || !ts.isArrayLiteralExpression(node)) return false;
  return node.elements.length === 1 && !ts.isSpreadElement(node.elements[0]);
}

function awaitsOrDeclares(callback, names) {
  let found = false;
  walk(callback, (node) => {
    if (ts.isAwaitExpression(node)) found = true;
    if (ts.isCallExpression(node) && callKind(node, names)) found = true;
  });
  return found;
}

/** `{ variables, list, header }` when `node` is a loop, else null. */
function loopOf(node, names) {
  if (ts.isForOfStatement(node) || ts.isForInStatement(node)) {
    const header = `${node.initializer.getText()} of ${node.expression.getText()}`;
    return { variables: [node.initializer], list: node.expression, header };
  }
  if (ts.isForStatement(node)) {
    const parts = [node.initializer, node.condition, node.incrementor];
    return { variables: parts, list: null, header: parts.map((p) => p?.getText() ?? "").join(";") };
  }
  if (!ts.isCallExpression(node) || !ts.isPropertyAccessExpression(node.expression)) return null;
  const method = node.expression.name.text;
  const [callback] = node.arguments;
  if (!["forEach", "map", "flatMap"].includes(method) || !callback) return null;
  if (method !== "forEach" && !(isFunction(callback) && awaitsOrDeclares(callback, names)))
    return null;
  const variables = isFunction(callback) ? callback.parameters.map((p) => p.name) : [];
  const list = node.expression.expression;
  const header = `${list.getText()}.${method}(${variables.map((v) => v.getText()).join(",")})`;
  return { variables, list, header };
}

function classify({ variables, list }, lists) {
  if (list && singleEntry(list, lists)) return null;
  const { names, strings, numbers, entries } = facts([...variables, list], lists);
  const all = names.flatMap(words);
  const theme = all.includes("theme") || [...strings].some((s) => THEME_VALUES.has(s));
  const sizes = [...numbers].filter((n) => n >= 320 && n <= 2560);
  const size = all.some((w) => SIZE_WORDS.has(w)) || sizes.length >= 2;
  if (!theme && !size) return null;
  return { over: [theme && "themes", size && "sizes"].filter(Boolean), entries };
}

/** A reason of at least three words in `// sweep:` on the loop's line, or in the comment above it. */
function hasReason(node, source) {
  const rows = source.text.split("\n");
  const starts = [lineOf(node)];
  if (ts.isCallExpression(node)) starts.push(lineOf(node.expression.name));
  // The message's own `<at least three words>` is not a reason.
  const reason = (row) => /\/\/\s*sweep:\s*(?!<)(\S+\s+\S+\s+\S+)/.test(row ?? "");
  return starts.some((line) => {
    if (reason(rows[line - 1])) return true;
    for (let at = line - 2; at >= 0 && rows[at].trim().startsWith("//"); at--) {
      if (reason(rows[at])) return true;
    }
    return false;
  });
}

function functionName(node) {
  if (ts.isFunctionDeclaration(node) || ts.isMethodDeclaration(node)) return node.name?.getText();
  if (isFunction(node) && ts.isVariableDeclaration(node.parent)) return node.parent.name.getText();
  return null;
}

/** The test around the loop, else the tests inside it, else the named function, else the file. */
function subjects(node, testsByNode) {
  for (let up = node.parent; up; up = up.parent) {
    if (testsByNode.has(up)) return [{ test: testsByNode.get(up) }];
  }
  const inside = [];
  walk(node, (child) => testsByNode.has(child) && inside.push({ test: testsByNode.get(child) }));
  if (inside.length > 0) return inside;
  for (let up = node.parent; up; up = up.parent) {
    const name = functionName(up);
    if (name) return [{ helper: name }];
  }
  return [{ helper: "(top of the file)" }];
}

/** `[{ subject, header, over, entries, answered, line }]` for one file read by `readFile`. */
export function scanLoops(file) {
  const lists = constLists(file.source);
  const testsByNode = new Map(file.tests.filter((t) => t.node).map((t) => [t.node, t]));
  const pairs = [];
  walk(file.source, (node) => {
    const loop = loopOf(node, file.names);
    const kind = loop && classify(loop, lists);
    if (!kind) return;
    for (const subject of subjects(node, testsByNode)) {
      pairs.push({
        subject,
        header: squash(loop.header),
        text: loop.header.replace(/\s+/g, " "),
        ...kind,
        answered: hasReason(node, file.source),
        line: lineOf(node),
      });
    }
  });
  return pairs;
}
