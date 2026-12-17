// CSS scroller discovery for the table-scroller containment guard (HEL-1026). Not a full CSS parser: it understands
// comments, comma selector lists, and rules nested in at-rules (`@media`, `@supports`, `@container`, `@layer`).

import fs from "fs";
import path from "path";

export interface DeclRule {
  selectors: string[];
  decls: Record<string, string[]>;
}

export interface Scroller {
  /** Path relative to `frontend/src/`. */
  file: string;
  selector: string;
}

export const SCROLL_VALUES = ["auto", "scroll", "overlay"];
export const OVERFLOW_PROPS = [
  "overflow",
  "overflow-x",
  "overflow-y",
  "overflow-inline",
  "overflow-block",
];
export const CONTAINING_POSITIONS = ["relative", "absolute", "fixed", "sticky"];

export function stripComments(css: string): string {
  return css.replace(/\/\*[\s\S]*?\*\//g, "");
}

function splitSelectors(selector: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let cur = "";
  for (const c of selector) {
    if (c === "(" || c === "[") depth++;
    if (c === ")" || c === "]") depth--;
    if (c === "," && depth === 0) {
      parts.push(cur.trim());
      cur = "";
    } else cur += c;
  }
  parts.push(cur.trim());
  return parts.filter((p) => p !== "");
}

function parseDecls(body: string): Record<string, string[]> {
  const decls: Record<string, string[]> = {};
  for (const part of body.split(";")) {
    const colon = part.indexOf(":");
    if (colon === -1) continue;
    const prop = part.slice(0, colon).trim().toLowerCase();
    const value = part
      .slice(colon + 1)
      .trim()
      .toLowerCase();
    (decls[prop] ??= []).push(value);
  }
  return decls;
}

/** Every rule that has declarations, at any at-rule depth, with its selector list split on top-level commas. */
export function parseDeclRules(css: string): DeclRule[] {
  const rules: DeclRule[] = [];
  let i = 0;
  while (i < css.length) {
    const open = css.indexOf("{", i);
    if (open === -1) break;
    let depth = 1;
    let j = open + 1;
    while (depth > 0 && j < css.length) {
      if (css[j] === "{") depth++;
      else if (css[j] === "}") depth--;
      j++;
    }
    // A statement at-rule (`@import "x.css";`) ends in `;` and belongs to no block: keep only what follows it.
    const raw = css.slice(i, open);
    const prelude = raw.slice(Math.max(raw.lastIndexOf(";"), raw.lastIndexOf("}")) + 1).trim();
    const body = css.slice(open + 1, j - 1);
    if (prelude.startsWith("@")) {
      if (/^@(media|supports|container|layer)/.test(prelude)) rules.push(...parseDeclRules(body));
    } else {
      rules.push({
        selectors: splitSelectors(prelude.replace(/\s+/g, " ")),
        decls: parseDecls(body),
      });
    }
    i = j;
  }
  return rules;
}

/** True when one declaration makes its box a user-scrollable region on some axis (a single-axis `overflow-y: auto`
 *  also makes `overflow-x` compute to `auto`, so every axis counts). `hidden`/`clip` are not user-pannable. */
export function declScrolls(prop: string, values: string[]): boolean {
  if (!OVERFLOW_PROPS.includes(prop)) return false;
  return values.some((v) =>
    v.split(/\s+/).some((token) => SCROLL_VALUES.includes(token.replace("!important", ""))),
  );
}

export function ruleScrolls(rule: DeclRule): boolean {
  return Object.entries(rule.decls).some(([prop, values]) => declScrolls(prop, values));
}

export function ruleContains(rule: DeclRule): boolean {
  return (rule.decls["position"] ?? []).some((v) =>
    CONTAINING_POSITIONS.includes(v.replace("!important", "").trim()),
  );
}

/** A rule that switches the box back to a non-containing position (a phone-width `@media` override, say). */
export function ruleResets(rule: DeclRule): boolean {
  return (rule.decls["position"] ?? []).some((v) =>
    ["static", "initial", "unset", "revert"].includes(v.replace("!important", "").trim()),
  );
}

export interface ScrollerFinding extends Scroller {
  /** Some rule for the same selector in the same file declares a containing-block `position` and none resets it. */
  contained: boolean;
}

export function discoverScrollers(file: string, css: string): ScrollerFinding[] {
  const rules = parseDeclRules(stripComments(css));
  const out = new Map<string, ScrollerFinding>();
  for (const rule of rules.filter(ruleScrolls))
    for (const selector of rule.selectors) {
      const same = rules.filter((r) => r.selectors.includes(selector));
      const contained = same.some(ruleContains) && !same.some(ruleResets);
      out.set(selector, { file, selector, contained });
    }
  return [...out.values()];
}

function walk(dir: string): string[] {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) return walk(full);
    return entry.name.endsWith(".css") ? [full] : [];
  });
}

/** Every scroller declared by any stylesheet under `srcRoot`, sorted by file then selector. */
export function discoverAll(srcRoot: string): ScrollerFinding[] {
  return walk(srcRoot)
    .sort()
    .flatMap((full) =>
      discoverScrollers(path.relative(srcRoot, full), fs.readFileSync(full, "utf-8")),
    );
}
