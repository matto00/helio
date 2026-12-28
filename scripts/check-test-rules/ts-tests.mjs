// The tests of a TypeScript or JavaScript file: `test`/`it` calls with a title and a function (design D4, D5).
import ts from "typescript";

import { significantLines } from "./similar.mjs";
import { isFunction, lineOf, squash, unwrap, walk } from "./ts-source.mjs";

const TEST_NAMES = ["test", "it", "xit", "fit", "xtest"];
const TEST_MODIFIERS = new Set(["only", "skip", "fixme", "fail", "each", "concurrent", "failing"]);
const DESCRIBE_MODIFIERS = new Set(["only", "skip", "fixme", "each", "serial", "parallel"]);

/** `test`, `it`, names bound to `*.extend(...)` and renamed imports of them. */
function testNames(source) {
  const names = new Set(TEST_NAMES);
  walk(source, (node) => {
    if (ts.isImportSpecifier(node) && TEST_NAMES.includes(node.propertyName?.text)) {
      names.add(node.name.text);
    }
    if (ts.isVariableDeclaration(node) && ts.isIdentifier(node.name)) {
      const value = unwrap(node.initializer);
      if (value && ts.isCallExpression(value) && ts.isPropertyAccessExpression(value.expression)) {
        if (value.expression.name.text === "extend") names.add(node.name.text);
      }
    }
  });
  return names;
}

/** The callee as a list of names: `it.only.each(table)` is ["it", "only", "each"]. */
function chain(expression) {
  if (ts.isIdentifier(expression)) return [expression.text];
  if (ts.isPropertyAccessExpression(expression)) {
    const head = chain(expression.expression);
    return head && [...head, expression.name.text];
  }
  if (ts.isCallExpression(expression)) return chain(expression.expression);
  if (ts.isTaggedTemplateExpression(expression)) return chain(expression.tag);
  return null;
}

export function callKind(call, names) {
  const parts = chain(call.expression);
  if (!parts) return null;
  const [head, ...rest] = parts;
  const describes = head === "describe" ? rest : rest[0] === "describe" ? rest.slice(1) : null;
  if (describes && (head === "describe" || names.has(head))) {
    return describes.every((m) => DESCRIBE_MODIFIERS.has(m)) ? "describe" : null;
  }
  return names.has(head) && rest.every((m) => TEST_MODIFIERS.has(m)) ? "test" : null;
}

function literalText(node) {
  if (ts.isStringLiteralLike(node)) return node.text;
  if (ts.isTemplateExpression(node)) return node.getText().slice(1, -1);
  if (ts.isBinaryExpression(node) && node.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const [left, right] = [literalText(node.left), literalText(node.right)];
    return left === null || right === null ? null : left + right;
  }
  return null;
}

/** The title and body of a `test(...)` call, or null when it isn't one (`test.skip(condition, "why")`). */
function titleAndBody(call) {
  const [first, ...rest] = call.arguments;
  if (!first || isFunction(unwrap(first))) return null;
  const literal = literalText(first);
  let body = rest.find((a) => isFunction(unwrap(a)));
  const last = rest.at(-1);
  if (!body && literal !== null && last && ts.isIdentifier(last)) body = last;
  if (!body) return null;
  const source = body.getText();
  // The function's own block, so its `async () =>` header is not counted as a line two tests share.
  const inner = (unwrap(body).body ?? body).getText();
  const title = literal ?? first.getText().replace(/\s+/g, " ");
  return { title, body: squash(source), lines: significantLines(inner) };
}

/** The string literals of every `tag:` property in an options object among the arguments. */
function tagsOf(call) {
  const tags = [];
  for (const arg of call.arguments) {
    if (!ts.isObjectLiteralExpression(arg)) continue;
    for (const property of arg.properties) {
      if (!ts.isPropertyAssignment(property) || property.name.getText() !== "tag") continue;
      const value = unwrap(property.initializer);
      const items = ts.isArrayLiteralExpression(value) ? value.elements : [value];
      tags.push(...items.filter(ts.isStringLiteralLike).map((item) => item.text));
    }
  }
  return tags;
}

const SKIPS = ["skip", "fixme", "xit", "xtest"];
const skips = (call) => (chain(call.expression) ?? []).some((part) => SKIPS.includes(part));

/** `{ tests, names, describeTags }`; each test carries the call node, so the loop scan can find it again. */
export function readTsTests(source) {
  const names = testNames(source);
  const tests = [];
  const describeTags = [];
  const visit = (node, inherited, off) => {
    let skipped = off;
    let tags = inherited;
    if (ts.isCallExpression(node)) {
      const kind = callKind(node, names);
      if (kind === "describe") {
        tags = [...inherited, ...tagsOf(node)];
        describeTags.push(...tagsOf(node));
        skipped ||= skips(node);
      }
      if (kind === "test") {
        const found = titleAndBody(node);
        if (found) {
          const off = skipped || skips(node);
          tests.push({
            ...found,
            skipped: off,
            line: lineOf(node),
            tags: [...inherited, ...tagsOf(node)],
            node,
          });
        }
      }
    }
    ts.forEachChild(node, (child) => visit(child, tags, skipped));
  };
  visit(source, [], false);
  return { tests, names, describeTags };
}
