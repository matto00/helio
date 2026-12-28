// The tests of a Scala spec: `"title" in`, `name in {`, `test("title")` and `"title".startedWith(...)` (design D4).
import { Unreadable } from "./git.mjs";
import { lexScala, matchBrackets } from "./scala-lex.mjs";
import { significantLines } from "./similar.mjs";

const VERBS = new Set(["in", "ignore"]);
const BRACKETS = ["(", "{", "["];

/** Where the operand that ends at token `end` starts: `"a"`, `name`, `x.y(z)`. */
function operandStart(tokens, partner, end) {
  const token = tokens[end];
  if (!token) return null;
  let start = end;
  if (token.text === ")" || token.text === "]") {
    start = partner.get(end);
    const before = tokens[start - 1];
    return before?.type === "word" || before?.text === ")" || before?.text === "]"
      ? operandStart(tokens, partner, start - 1)
      : start;
  }
  if (token.type !== "word" && token.type !== "string") return null;
  return tokens[start - 1]?.text === "." ? operandStart(tokens, partner, start - 2) : start;
}

/** The start of the whole expression that ends at `end`, over every `+`. */
function expressionStart(tokens, partner, end) {
  let start = operandStart(tokens, partner, end);
  while (start !== null && tokens[start - 1]?.text === "+") {
    start = operandStart(tokens, partner, start - 2);
  }
  return start;
}

/** A title made of literals only is their text; any other is its source, on one line. */
function titleOf(text, tokens, start, end) {
  const slice = tokens.slice(start, end + 1);
  const literals = slice.every((t, i) => (i % 2 === 0 ? t.type === "string" : t.text === "+"));
  if (literals)
    return slice
      .filter((t) => t.type === "string")
      .map((t) => t.value)
      .join("");
  const source = text.slice(tokens[start].start, tokens[end].end);
  return source.replace(/"\s*\+\s*"/g, "").replace(/\s+/g, " ");
}

/** A body never runs over these, and these carry one on even from a new line. */
const ENDS_BODY = new Set([")", "]", "}", ";", ","]);
const CARRIES_ON = new Set([".", "with", "catch", "finally"]);

/**
 * The last token of the body that starts at `from`: every bracket group that follows, and everything else on the same
 * line, such as `new X with Y { ... }`, `withServer(x).run { ... }` or `try { ... } finally { ... }`.
 */
function bodyEnd(text, tokens, partner, from) {
  let last = BRACKETS.includes(tokens[from]?.text) ? partner.get(from) : from;
  for (;;) {
    const next = tokens[last + 1];
    if (!next || ENDS_BODY.has(next.text)) return last;
    if (BRACKETS.includes(next.text)) last = partner.get(last + 1);
    else if (CARRIES_ON.has(next.text) || !text.slice(tokens[last].end, next.start).includes("\n"))
      last++;
    else return last;
  }
}

/** The body from `from`, over every bracket group of a wrapper such as `withServer(x) { fake => ... }`. */
function bodyFrom(text, tokens, partner, from) {
  const last = bodyEnd(text, tokens, partner, from);
  const body = tokens
    .slice(from, last + 1)
    .map((t) => t.text)
    .join("");
  const source = text.slice(tokens[from]?.start ?? text.length, tokens[last]?.end ?? text.length);
  return { body, lines: significantLines(source) };
}

/** `"title" in {`, `"title" taggedAs Tag in {`, `name in {`, `"title" ignore {`. */
function verbTest(text, tokens, partner, i) {
  const next = tokens[i + 1];
  if (!next || !(next.text === "{" || next.text === "(" || next.type === "word")) return null;
  let end = i - 1;
  // `"title" taggedAs Tag in` and `taggedAs(A, B) in`: the title ends before `taggedAs`.
  if (tokens[end]?.text === ")" && tokens[partner.get(end) - 1]?.text === "taggedAs") {
    end = partner.get(end) - 2;
  } else {
    const tag = operandStart(tokens, partner, end);
    if (tag !== null && tokens[tag - 1]?.text === "taggedAs") end = tag - 2;
  }
  const start = end >= 0 ? expressionStart(tokens, partner, end) : null;
  if (start === null) return null;
  const hasString = tokens.slice(start, end + 1).some((t) => t.type === "string");
  const bareName = start === end && tokens[end].type === "word" && next.text === "{";
  if (!hasString && !bareName) return null;
  const skipped = tokens[i].text === "ignore";
  return {
    title: titleOf(text, tokens, start, end),
    skipped,
    ...bodyFrom(text, tokens, partner, i + 1),
  };
}

/** `"title".startedWith(group)(body)`: this repository's `TogetherCases` form of `"title" in`. */
function startedWithTest(text, tokens, partner, i) {
  if (tokens[i - 1]?.text !== "." || tokens[i + 1]?.text !== "(") return null;
  const start = expressionStart(tokens, partner, i - 2);
  if (start === null || !tokens.slice(start, i - 1).some((t) => t.type === "string")) return null;
  const body = bodyFrom(text, tokens, partner, partner.get(i + 1) + 1);
  return { title: titleOf(text, tokens, start, i - 2), ...body };
}

function funTest(text, tokens, partner, i) {
  const before = tokens[i - 1]?.text;
  if (tokens[i + 1]?.text !== "(" || before === "." || before === "def") return null;
  const close = partner.get(i + 1);
  if (tokens[close + 1]?.text !== "{") return null;
  let end = i + 2;
  while (end < close && tokens[end].text !== ",") end = (partner.get(end) ?? end) + 1;
  if (end === i + 2 || !tokens.slice(i + 2, end).some((t) => t.type === "string")) return null;
  return {
    title: titleOf(text, tokens, i + 2, end - 1),
    ...bodyFrom(text, tokens, partner, close + 1),
  };
}

export function readScalaTests(path, text) {
  try {
    const tokens = lexScala(text);
    const partner = matchBrackets(tokens);
    const tests = [];
    tokens.forEach((token, i) => {
      if (token.type !== "word") return;
      let found = null;
      if (VERBS.has(token.text)) found = verbTest(text, tokens, partner, i);
      else if (token.text === "startedWith") found = startedWithTest(text, tokens, partner, i);
      else if (token.text === "test") found = funTest(text, tokens, partner, i);
      if (found) tests.push({ ...found, line: text.slice(0, token.start).split("\n").length });
    });
    return tests;
  } catch (error) {
    throw new Unreadable("parse", `can't parse ${path}: ${error.message}`);
  }
}
