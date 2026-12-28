// Small helpers over the `typescript` syntax tree, shared by the test reader and the loop scan.
import ts from "typescript";

import { Unreadable } from "./git.mjs";

export function parseSource(path, text) {
  const kind = /\.[jt]sx$/.test(path)
    ? ts.ScriptKind.TSX
    : /\.[mc]?js$/.test(path)
      ? ts.ScriptKind.JS
      : ts.ScriptKind.TS;
  const source = ts.createSourceFile(path, text, ts.ScriptTarget.Latest, true, kind);
  const [first] = source.parseDiagnostics;
  if (first) {
    const { line } = source.getLineAndCharacterOfPosition(first.start);
    const why = ts.flattenDiagnosticMessageText(first.messageText, " ");
    throw new Unreadable("parse", `can't parse ${path}:${line + 1}: ${why}`);
  }
  return source;
}

export const lineOf = (node) =>
  node.getSourceFile().getLineAndCharacterOfPosition(node.getStart()).line + 1;

export const squash = (text) => text.replace(/\s+/g, "");

export function walk(node, visit) {
  visit(node);
  ts.forEachChild(node, (child) => walk(child, visit));
}

export function unwrap(node) {
  while (
    node &&
    (ts.isParenthesizedExpression(node) ||
      ts.isAsExpression(node) ||
      ts.isSatisfiesExpression(node) ||
      ts.isNonNullExpression(node))
  ) {
    node = node.expression;
  }
  return node;
}

export const isFunction = (node) =>
  Boolean(node) && (ts.isArrowFunction(node) || ts.isFunctionExpression(node));
