// Parsing and comparison helpers for check-schema-drift (moved verbatim from the entry).

// HEL-1574: split a param list on commas outside `[...]`, so a type application such as
// `Map[String, Double]` stays one parameter instead of yielding a bogus `Double]` field.
export function splitTopLevelCommas(text) {
  const parts = [];
  let depth = 0;
  let current = "";
  for (const ch of text) {
    if (ch === "[") depth += 1;
    if (ch === "]") depth -= 1;
    if (ch === "," && depth === 0) {
      parts.push(current);
      current = "";
    } else {
      current += ch;
    }
  }
  parts.push(current);
  return parts;
}

export function parseCaseClasses(src) {
  const map = new Map();
  const re = /case class\s+(\w+)\s*\(([^)]*)\)/gs;
  for (const match of src.matchAll(re)) {
    const [, name, paramsRaw] = match;
    const fields = splitTopLevelCommas(paramsRaw)
      .map((p) => p.trim())
      .filter(Boolean)
      .map((p) => {
        // strip default value, then take the param name before `:`
        const noDefault = p.split("=")[0].trim();
        const ident = noDefault.split(":")[0].trim();
        return ident.replace(/^`(.+)`$/, "$1"); // unwrap backticked keywords
      })
      .filter(Boolean);
    map.set(name, fields);
  }
  return map;
}

export function extractBetween(src, startMarker, endMarker, file) {
  const startIdx = src.indexOf(startMarker);
  if (startIdx === -1) throw new Error(`${file}: could not find "${startMarker}"`);
  const endIdx = src.indexOf(endMarker, startIdx + startMarker.length);
  if (endIdx === -1)
    throw new Error(`${file}: could not find "${endMarker}" after "${startMarker}"`);
  return src.slice(startIdx, endIdx);
}

// HEL-928: widened from [a-zA-Z0-9] to also allow underscore — several assistant tool-schema
// enums (e.g. "rest_api") use snake_case values that the original alnum-only pattern silently
// dropped, which would have made the new AssistantProposalToolSchemas parity checks below
// falsely report every snake_case enum value as missing.
export function extractQuoted(str) {
  return [...str.matchAll(/"([a-zA-Z0-9_]+)"/g)].map((m) => m[1]);
}

export function getEnumAt(schema, path, file) {
  let node = schema;
  for (const key of path) {
    node = node?.[key];
    if (node === undefined) {
      throw new Error(`${file}: no node at ${path.join(".")}`);
    }
  }
  if (!Array.isArray(node)) throw new Error(`${file}: ${path.join(".")} is not an enum array`);
  return node;
}

// HEL-1467: the per-branch `const` values at a wildcard path (`*` = every element of the array at
// that point), e.g. ["oneOf", "*", "properties", "type", "const"]. Fails loudly when the path
// resolves to nothing or to a non-string, so a renamed schema cannot make the surface vacuous.
export function getConstGroupAt(schema, path, file) {
  function walk(node, rest, walked) {
    if (rest.length === 0) {
      if (typeof node !== "string") {
        throw new Error(`${file}: ${walked.join(".")} is not a string const`);
      }
      return [node];
    }
    const [head, ...tail] = rest;
    if (head === "*") {
      if (!Array.isArray(node)) throw new Error(`${file}: ${walked.join(".")} is not an array`);
      return node.flatMap((child, i) => walk(child, tail, [...walked, String(i)]));
    }
    if (node?.[head] === undefined)
      throw new Error(`${file}: no node at ${[...walked, head].join(".")}`);
    return walk(node[head], tail, [...walked, head]);
  }
  const values = walk(schema, path, []);
  if (values.length === 0)
    throw new Error(`${file}: ${path.join(".")} resolved to no const values`);
  return values;
}

export function compareSets(actual, canonical, label) {
  const actualSet = new Set(actual);
  const canonicalSet = new Set(canonical);
  const missing = canonical.filter((t) => !actualSet.has(t));
  const extra = actual.filter((t) => !canonicalSet.has(t));
  if (!missing.length && !extra.length) return null;
  const parts = [`${label}:`];
  if (missing.length) parts.push(`  missing: ${missing.join(", ")}`);
  if (extra.length) parts.push(`  unexpected: ${extra.join(", ")}`);
  return parts.join("\n");
}
