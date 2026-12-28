// A small Scala lexer: enough to tell code from comments and strings, and to match brackets.

const WORD = /[A-Za-z0-9_$]/;
const SYMBOL = /[+\-*/<>=!&|^~?:%#@\\]/;

/** Tokens `{ type: "string"|"word"|"symbol"|"punct", text, value?, start, end }`. Throws on a source it can't follow. */
export function lexScala(text) {
  const tokens = [];
  let at = 0;
  const fail = (what, where) => {
    const line = text.slice(0, where).split("\n").length;
    throw new Error(`line ${line}: ${what}`);
  };
  const push = (type, start, extra) =>
    tokens.push({ type, text: text.slice(start, at), start, end: at, ...extra });

  function blockComment() {
    const start = at;
    let depth = 0;
    do {
      if (text.startsWith("/*", at)) (depth++, (at += 2));
      else if (text.startsWith("*/", at)) (depth--, (at += 2));
      else if (at >= text.length) fail("unterminated comment", start);
      else at++;
    } while (depth > 0);
  }

  /** Skips `${ ... }` inside an interpolated string. */
  function interpolation() {
    const start = at;
    let depth = 0;
    for (;;) {
      if (at >= text.length) fail("unterminated interpolation", start);
      const char = text[at];
      if (char === '"') string(/[A-Za-z_]/.test(text[at - 1]));
      else if (text.startsWith("/*", at)) blockComment();
      else if (char === "'") quote();
      else {
        at++;
        if (char === "{") depth++;
        if (char === "}" && --depth === 0) return;
      }
    }
  }

  /** At a `"`: moves past the string and returns its raw content. */
  function string(interpolated) {
    const start = at;
    const triple = text.startsWith('"""', at);
    const close = triple ? '"""' : '"';
    at += close.length;
    for (;;) {
      if (at >= text.length || (!triple && text[at] === "\n")) fail("unterminated string", start);
      if (text.startsWith(close, at)) {
        // `""""` ends a triple string whose last character is a quote.
        if (triple && text[at + 3] === '"') at++;
        else break;
      } else if (!triple && text[at] === "\\") at += 2;
      else if (interpolated && text.startsWith("$$", at)) at += 2;
      else if (interpolated && text.startsWith("${", at)) (at++, interpolation());
      else at++;
    }
    at += close.length;
    return text.slice(start + close.length, at - close.length);
  }

  /** A character literal, or the lone quote of a symbol. */
  function quote() {
    const literal = /^'(\\u+[0-9a-fA-F]{4}|\\.|[^\\'\n])'/.exec(text.slice(at, at + 10));
    at += literal ? literal[0].length : 1;
  }

  while (at < text.length) {
    const start = at;
    const char = text[at];
    if (/\s/.test(char)) at++;
    else if (text.startsWith("//", at)) {
      const end = text.indexOf("\n", at);
      at = end < 0 ? text.length : end;
    } else if (text.startsWith("/*", at)) blockComment();
    else if (char === '"') {
      const value = string(false);
      push("string", start, { value });
    } else if (char === "'") {
      quote();
      push("word", start);
    } else if (char === "`") {
      const end = text.indexOf("`", at + 1);
      if (end < 0) fail("unterminated back-quoted name", start);
      at = end + 1;
      push("word", start);
    } else if (WORD.test(char)) {
      while (at < text.length && WORD.test(text[at])) at++;
      if (text[at] === '"') {
        const value = string(true);
        push("string", start, { value });
      } else push("word", start);
    } else if (SYMBOL.test(char)) {
      while (at < text.length && SYMBOL.test(text[at]) && !/^\/[/*]/.test(text.slice(at, at + 2)))
        at++;
      push("symbol", start);
    } else {
      at++;
      push("punct", start);
    }
  }
  return tokens;
}

const OPEN = { "(": ")", "[": "]", "{": "}" };

/** For every bracket token, the index of its partner. */
export function matchBrackets(tokens) {
  const partner = new Map();
  const stack = [];
  tokens.forEach((token, index) => {
    if (token.type !== "punct") return;
    if (OPEN[token.text]) stack.push(index);
    else if (Object.values(OPEN).includes(token.text)) {
      const open = stack.pop();
      if (open === undefined || OPEN[tokens[open].text] !== token.text) {
        throw new Error(`unbalanced "${token.text}" at offset ${token.start}`);
      }
      partner.set(open, index).set(index, open);
    }
  });
  if (stack.length > 0) throw new Error(`unclosed "${tokens[stack.at(-1)].text}"`);
  return partner;
}
