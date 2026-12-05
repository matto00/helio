// Hand-rolled JsObject schema parsing for the AssistantProposal*.scala files (moved verbatim from the
// entry; the helpers that read the files' text close over them, loaded when the factory is called).
// HEL-1983: the schema vals are split across the trait file and its AssistantProposal*Schemas helper
// objects, so each named val is looked up in the whole file set and must appear exactly once.
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

import { extractQuoted } from "./parse.mjs";
import { assistantToolSchemasDir, assistantToolSchemasFilePattern, repoRoot } from "./paths.mjs";

// Strip `//` and `/* */` comments before parsing — naive stripping would corrupt description
// strings containing "://" (e.g. "https://dashboard.stripe.com/apikeys") or stray quotes inside
// a doc comment, so this tracks string-literal state and only treats `/` `*` as comment markers
// outside one.
export function stripComments(src) {
  let out = "";
  let inStr = false;
  for (let i = 0; i < src.length; i++) {
    const c = src[i];
    if (inStr) {
      out += c;
      if (c === "\\") out += src[++i] ?? "";
      else if (c === '"') inStr = false;
      continue;
    }
    if (c === '"') {
      inStr = true;
      out += c;
      continue;
    }
    if (c === "/" && src[i + 1] === "/") {
      const nl = src.indexOf("\n", i);
      i = nl === -1 ? src.length : nl - 1;
      continue;
    }
    if (c === "/" && src[i + 1] === "*") {
      const end = src.indexOf("*/", i + 2);
      i = end === -1 ? src.length : end + 1;
      continue;
    }
    out += c;
  }
  return out;
}

export function createAssistantScala() {
  const assistantFileNames = readdirSync(assistantToolSchemasDir)
    .filter((f) => assistantToolSchemasFilePattern.test(f))
    .sort();
  if (assistantFileNames.length === 0)
    throw new Error(`${assistantToolSchemasDir}: no AssistantProposal*.scala files found`);
  const assistantFiles = assistantFileNames.map((name) => ({
    name,
    src: stripComments(readFileSync(join(assistantToolSchemasDir, name), "utf8")),
  }));
  const assistantFileSet = `${assistantToolSchemasDir}/{${assistantFileNames.join(",")}}`;

  function findMatchingParen(src, openIdx, where = assistantFileSet) {
    let depth = 0;
    for (let i = openIdx; i < src.length; i++) {
      if (src[i] === "(") depth++;
      else if (src[i] === ")") {
        depth--;
        if (depth === 0) return i;
      }
    }
    throw new Error(`${where}: unbalanced parens from index ${openIdx}`);
  }

  // Split a JsObject(...)'s inner body on top-level commas only — commas nested inside a
  // parenthesized/bracketed value or a string literal don't count.
  function splitTopLevel(str) {
    const parts = [];
    let depth = 0;
    let cur = "";
    let inStr = false;
    for (let i = 0; i < str.length; i++) {
      const c = str[i];
      if (inStr) {
        cur += c;
        if (c === "\\") cur += str[++i] ?? "";
        else if (c === '"') inStr = false;
        continue;
      }
      if (c === '"') inStr = true;
      if (c === "(" || c === "[") depth++;
      if (c === ")" || c === "]") depth--;
      if (c === "," && depth === 0) {
        parts.push(cur);
        cur = "";
        continue;
      }
      cur += c;
    }
    if (cur.trim()) parts.push(cur);
    return parts;
  }

  // Parse a JsObject(...) body's top-level `"key" -> <value>` entries into [key, valueSrc] pairs.
  function topLevelEntries(body) {
    return splitTopLevel(body)
      .map((part) => part.trim())
      .filter(Boolean)
      .map((part) => {
        const m = /^"([^"]+)"\s*->\s*([\s\S]*)$/.exec(part);
        return m ? [m[1], m[2].trim()] : null;
      })
      .filter(Boolean);
  }

  // Extract the body of `[private] val <name>: JsObject = JsObject(...)`.
  function extractValBody(name) {
    const marker = new RegExp(`val\\s+${name}\\s*:\\s*JsObject\\s*=\\s*JsObject\\(`);
    const hits = assistantFiles.map((f) => ({ f, m: marker.exec(f.src) })).filter((h) => h.m);
    if (hits.length === 0)
      throw new Error(`${assistantFileSet}: could not find "val ${name}: JsObject" in any file`);
    if (hits.length > 1)
      throw new Error(
        `${assistantFileSet}: "val ${name}: JsObject" is defined in ${hits.length} files (${hits
          .map((h) => h.f.name)
          .join(", ")}); it must appear exactly once`,
      );
    const { f, m } = hits[0];
    const openIdx = m.index + m[0].length - 1;
    const closeIdx = findMatchingParen(f.src, openIdx, join(assistantToolSchemasDir, f.name));
    return f.src.slice(openIdx + 1, closeIdx);
  }

  // Resolve a top-level `"properties" -> JsObject(...)` entry's body from a schema val's body.
  function propertiesBody(valBody, name) {
    const entry = topLevelEntries(valBody).find(([k]) => k === "properties");
    if (!entry) throw new Error(`${name}: no top-level "properties" entry found`);
    const openIdx = entry[1].indexOf("(");
    return entry[1].slice(openIdx + 1, findMatchingParen(entry[1], openIdx));
  }

  function scalaSchemaPropertyNames(name) {
    return new Set(topLevelEntries(propertiesBody(extractValBody(name), name)).map(([k]) => k));
  }

  // Read the enum values off a top-level `"<field>" -> enumSchema(...)` (helper call) or
  // `"<field>" -> JsObject(..., "enum" -> JsArray(...), ...)` (inline literal) property entry.
  // Scoped to the matched `enumSchema(...)`/`JsArray(...)` argument list only — extractQuoted over
  // the WHOLE property value would also pick up sibling keys like "type"/"description".
  function scalaSchemaEnumValues(name, field) {
    const props = topLevelEntries(propertiesBody(extractValBody(name), name));
    const entry = props.find(([k]) => k === field);
    if (!entry) throw new Error(`${name}: no "${field}" property found`);
    const valueSrc = entry[1];

    const enumSchemaIdx = valueSrc.indexOf("enumSchema(");
    if (enumSchemaIdx !== -1) {
      const openIdx = enumSchemaIdx + "enumSchema".length;
      const args = valueSrc.slice(openIdx + 1, findMatchingParen(valueSrc, openIdx));
      // HEL-1459: the patch-set kind enum reads the single backend list instead of repeating literals.
      if (args.includes("PatchSetTargetKinds.All")) {
        const kindsSrc = stripComments(
          readFileSync(
            join(
              repoRoot,
              "backend/src/main/scala/com/helio/domain/patchsets/PatchSetTargetKinds.scala",
            ),
            "utf8",
          ),
        );
        const m = /val All: Vector\[String\] = Vector\(([^)]*)\)/.exec(kindsSrc);
        if (!m)
          throw new Error(
            "PatchSetTargetKinds.scala: no `val All: Vector[String] = Vector(...)` found",
          );
        return new Set(extractQuoted(m[1]));
      }
      return new Set(extractQuoted(args));
    }

    const enumKeyIdx = valueSrc.indexOf('"enum"');
    if (enumKeyIdx !== -1) {
      const arrayMarkerIdx = valueSrc.indexOf("JsArray(", enumKeyIdx);
      const openIdx = arrayMarkerIdx + "JsArray".length;
      // HEL-1779: the Output kind enum is derived from `OutputKind.all`; read the same canonical set from
      // `OutputKind.fromString` (the one place each kind's string is written out in the domain model).
      if (
        valueSrc.slice(openIdx + 1, findMatchingParen(valueSrc, openIdx)).includes("OutputKind.all")
      ) {
        const modelSrc = stripComments(
          readFileSync(
            join(repoRoot, "backend/src/main/scala/com/helio/domain/model/model.scala"),
            "utf8",
          ),
        );
        const objStart = modelSrc.indexOf("object OutputKind {");
        if (objStart === -1) throw new Error("model.scala: no `object OutputKind {` found");
        const fromStr = /def fromString\(s: String\)[^=]*=\s*s match \{([\s\S]*?)\n {2}\}/.exec(
          modelSrc.slice(objStart),
        );
        if (!fromStr) throw new Error("model.scala: no OutputKind.fromString match found");
        const kinds = [...fromStr[1].matchAll(/case "([a-z_]+)"\s*=>\s*Right\(/g)].map((m) => m[1]);
        if (kinds.length === 0)
          throw new Error("model.scala: OutputKind.fromString lists no kinds");
        return new Set(kinds);
      }
      return new Set(
        extractQuoted(valueSrc.slice(openIdx + 1, findMatchingParen(valueSrc, openIdx))),
      );
    }

    throw new Error(`${name}.${field}: no enumSchema(...) or "enum" -> JsArray(...) found`);
  }
  return { scalaSchemaPropertyNames, scalaSchemaEnumValues };
}
