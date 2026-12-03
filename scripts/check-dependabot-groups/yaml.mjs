// YAML subset parser for .github/dependabot.yml (moved verbatim from check-dependabot-groups.mjs).

// ---------------------------------------------------------------------------
// YAML subset parser
// ---------------------------------------------------------------------------

function stripComment(raw) {
  let quote = null;
  for (let i = 0; i < raw.length; i++) {
    const ch = raw[i];
    if (quote) {
      if (ch === quote) quote = null;
    } else if (ch === '"' || ch === "'") {
      quote = ch;
    } else if (ch === "#" && (i === 0 || /\s/.test(raw[i - 1]))) {
      return raw.slice(0, i);
    }
  }
  return raw;
}

function unquote(s) {
  const t = s.trim();
  if (t.length >= 2 && (t[0] === '"' || t[0] === "'") && t[t.length - 1] === t[0]) {
    return t.slice(1, -1);
  }
  return t;
}

function parseFlowSequence(s) {
  const inner = s.slice(1, -1).trim();
  if (inner === "") return [];
  const items = [];
  let current = "";
  let quote = null;
  for (const ch of inner) {
    if (quote) {
      current += ch;
      if (ch === quote) quote = null;
    } else if (ch === '"' || ch === "'") {
      quote = ch;
      current += ch;
    } else if (ch === ",") {
      items.push(unquote(current));
      current = "";
    } else {
      current += ch;
    }
  }
  items.push(unquote(current));
  return items.filter((i) => i !== "");
}

function parseScalar(s) {
  const t = s.trim();
  if (t.startsWith("[") && t.endsWith("]")) return parseFlowSequence(t);
  const v = unquote(t);
  if (/^-?\d+$/.test(v) && t === v) return Number(v);
  return v;
}

function tokenize(text) {
  const tokens = [];
  text.split("\n").forEach((raw, idx) => {
    const stripped = stripComment(raw);
    if (stripped.trim() === "") return;
    tokens.push({
      indent: stripped.match(/^ */)[0].length,
      text: stripped.trim(),
      line: idx + 1,
    });
  });
  return tokens;
}

function parseNode(tokens, pos, indent) {
  if (tokens[pos].text === "-" || tokens[pos].text.startsWith("- ")) {
    return parseSequence(tokens, pos, indent);
  }
  return parseMapping(tokens, pos, indent);
}

function parseSequence(tokens, pos, indent) {
  const items = [];
  while (
    pos < tokens.length &&
    tokens[pos].indent === indent &&
    tokens[pos].text.startsWith("- ")
  ) {
    const head = tokens[pos];
    const inline = head.text.slice(2).trim();
    const childIndent = indent + 2;
    pos++;
    const rest = [];
    while (pos < tokens.length && tokens[pos].indent > indent) {
      rest.push(tokens[pos]);
      pos++;
    }
    if (/^[^:]+:(\s|$)/.test(inline)) {
      const sub = [{ indent: childIndent, text: inline, line: head.line }, ...rest];
      items.push(parseMapping(sub, 0, childIndent)[0]);
    } else {
      items.push(parseScalar(inline));
    }
  }
  return [items, pos];
}

function parseMapping(tokens, pos, indent) {
  const obj = {};
  while (
    pos < tokens.length &&
    tokens[pos].indent === indent &&
    !tokens[pos].text.startsWith("- ")
  ) {
    const token = tokens[pos];
    const m = /^([^:]+):\s*(.*)$/.exec(token.text);
    if (!m) throw new Error(`unparsable line ${token.line}: ${token.text}`);
    const key = unquote(m[1]);
    const rest = m[2].trim();
    pos++;
    if (rest !== "") {
      obj[key] = parseScalar(rest);
      continue;
    }
    const next = tokens[pos];
    const isNestedBlock =
      next && (next.indent > indent || (next.indent === indent && next.text.startsWith("- ")));
    if (isNestedBlock) {
      const [value, nextPos] = parseNode(tokens, pos, next.indent);
      obj[key] = value;
      pos = nextPos;
    } else {
      obj[key] = null;
    }
  }
  return [obj, pos];
}

/** Parse the dependabot config subset into `{ version, updates: [...] }`. */
export function parseDependabotYaml(text) {
  const tokens = tokenize(text);
  if (tokens.length === 0) return {};
  return parseMapping(tokens, 0, tokens[0].indent)[0];
}
