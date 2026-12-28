import fs from "fs";
import path from "path";

// Theme-size parity guard (HEL-2299). Browser tests of layout and behaviour run in ONE theme. That is only
// safe while a theme changes paint and nothing else, which this file enforces: every rule whose selector
// names `data-theme`, or that sits in a `prefers-color-scheme` query (nested rules included), may set paint
// properties and paint-valued custom properties only. Anything that could move or resize a box fails.
//
// Limits: it reads stylesheets. A size chosen from TypeScript by theme is not seen; there is none today. It judges a
// value by its shape, so `none` and a shadow-shaped value pass even if a rule elsewhere used the token for something else.

const SRC = path.join(__dirname, "..");

interface Sheet {
  file: string;
  css: string;
}

interface Declaration {
  file: string;
  selector: string;
  prop: string;
  value: string;
  themed: boolean;
}

/** A brace-aware scan: comments go, and `;`, `{`, `}` inside quotes or parentheses do not split. */
function scan({ file, css }: Sheet): Declaration[] {
  const text = css.replace(/\/\*[\s\S]*?\*\//g, " ");
  const out: Declaration[] = [];
  const stack: { selector: string; themed: boolean }[] = [];
  let buffer = "";
  let quote = "";
  let parens = 0;
  const flush = () => {
    const top = stack[stack.length - 1];
    const colon = buffer.indexOf(":");
    if (top && colon > 0) {
      const prop = buffer.slice(0, colon).trim();
      const value = buffer.slice(colon + 1).trim();
      out.push({ file, selector: top.selector, prop, value, themed: top.themed });
    }
    buffer = "";
  };
  for (let i = 0; i < text.length; i += 1) {
    const ch = text[i];
    if (quote) {
      if (ch === "\\") buffer += ch + (text[(i += 1)] ?? "");
      else {
        if (ch === quote) quote = "";
        buffer += ch;
      }
      continue;
    }
    if (ch === '"' || ch === "'") quote = ch;
    else if (ch === "(") parens += 1;
    else if (ch === ")") parens -= 1;
    else if (parens === 0 && ch === "{") {
      const selector = buffer.trim().replace(/\s+/g, " ");
      const parent = stack[stack.length - 1];
      const themed = (parent?.themed ?? false) || /data-theme|prefers-color-scheme/i.test(selector);
      stack.push({ selector: parent ? `${parent.selector} ${selector}` : selector, themed });
      buffer = "";
      continue;
    } else if (parens === 0 && ch === ";") {
      flush();
      continue;
    } else if (parens === 0 && ch === "}") {
      flush();
      stack.pop();
      continue;
    }
    buffer += ch;
  }
  return out;
}

/** Splits on `separator` outside parentheses and quotes; empty parts dropped. */
function split(value: string, separator: "," | " "): string[] {
  const parts: string[] = [];
  let depth = 0;
  let part = "";
  for (const ch of value.replace(/\s+/g, " ")) {
    if (ch === "(") depth += 1;
    if (ch === ")") depth -= 1;
    if (depth === 0 && ch === separator) {
      parts.push(part.trim());
      part = "";
    } else part += ch;
  }
  parts.push(part.trim());
  return parts.filter(Boolean);
}

const PAINT_PROPERTY =
  /^(color|color-scheme|box-shadow|text-shadow|fill|stroke|[a-z-]+-color|background|background-(?!size$|position)[a-z-]+)$/;
const COLOUR =
  /^(#[0-9a-f]{3,8}|(rgba?|hsla?|hwb|lab|lch|oklab|oklch|color|color-mix|light-dark)\(.*\)|transparent|currentcolor|white|black|canvas|canvastext)$/i;
const IMAGE = /^(none|url\(.*\)|(repeating-)?(linear|radial|conic)-gradient\(.*\))$/i;
const LENGTH = /^-?(\d*\.)?\d+(px|rem|em)$|^0$/;

/** Custom properties that are numbers on purpose, by exact name. */
const NUMBER_TOKENS = new Set(["--panel-secondary-text-mix"]);
/** The one theme rule that changes layout: the landing page shows the picture of the current theme. */
const LAYOUT_EXCEPTIONS = [
  { file: "landing/landing.nav.css", selector: ':root[data-theme="dark"] .img-l', prop: "display" },
  { file: "landing/landing.nav.css", selector: ':root[data-theme="dark"] .img-d', prop: "display" },
];

type Definitions = Map<string, string[]>;

function isPaintValue(value: string, defs: Definitions, seen: Set<string>): boolean {
  const layers = split(value, ",");
  if (layers.length === 0) return false;
  return layers.every((layer) => {
    const words = split(layer, " ");
    if (words.length === 1) {
      return (
        COLOUR.test(words[0]) ||
        IMAGE.test(words[0]) ||
        aliasPasses(words[0], seen, defs, (v, s) => isPaintValue(v, defs, s))
      );
    }
    // A shadow layer: `inset`, two to four lengths and exactly one colour. Without the colour it is a size list
    // (`8px 12px`), and an image in its place is a shorthand with a size (`url(a.png) 8px 8px`).
    const lengths = words.filter((w) => LENGTH.test(w)).length;
    const rest = words.filter((w) => !LENGTH.test(w) && w !== "inset");
    return (
      lengths >= 2 &&
      lengths <= 4 &&
      rest.length === 1 &&
      isColourWord(rest[0], defs, new Set(seen))
    );
  });
}

/** A `var()` passes only when every definition of its token does; unknown names and cycles fail. */
function aliasPasses(
  word: string,
  seen: Set<string>,
  defs: Definitions,
  passes: (value: string, seen: Set<string>) => boolean,
): boolean {
  const alias = /^var\(\s*(--[\w-]+)\s*(,.*)?\)$/.exec(word);
  if (!alias) return false;
  const [, name] = alias;
  const values = defs.get(name);
  if (!values || seen.has(name)) return false;
  return values.every((v) => passes(v, new Set([...seen, name])));
}

function isColourWord(word: string, defs: Definitions, seen: Set<string>): boolean {
  return COLOUR.test(word) || aliasPasses(word, seen, defs, (v, s) => isColourWord(v, defs, s));
}

/** Drops every parenthesised part, however deeply nested. */
function outsideParens(value: string): string {
  const next = value.replace(/\([^()]*\)/g, "");
  return next === value ? value : outsideParens(next);
}

function findings(sheets: Sheet[]): { themeDeclarations: number; bad: string[] } {
  const all = sheets.flatMap(scan);
  const defs: Definitions = new Map();
  for (const d of all) {
    if (d.prop.startsWith("--")) defs.set(d.prop, [...(defs.get(d.prop) ?? []), d.value]);
  }
  const themed = all.filter((d) => d.themed);
  const bad = themed.filter((d) => {
    if (d.prop.startsWith("--")) {
      return !NUMBER_TOKENS.has(d.prop) && !isPaintValue(d.value, defs, new Set([d.prop]));
    }
    if (
      LAYOUT_EXCEPTIONS.some(
        (e) => e.file === d.file && e.selector === d.selector && e.prop === d.prop,
      )
    )
      return false;
    // `background: url(x) center / cover` sets a size through the shorthand.
    if (d.prop === "background" && outsideParens(d.value).includes("/")) return true;
    return !PAINT_PROPERTY.test(d.prop);
  });
  return {
    themeDeclarations: themed.length,
    bad: bad.map((d) => `${d.file} | ${d.selector} | ${d.prop}: ${d.value}`),
  };
}

function stylesheets(dir: string): Sheet[] {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) return stylesheets(full);
    if (!entry.name.endsWith(".css")) return [];
    return [{ file: path.relative(SRC, full), css: fs.readFileSync(full, "utf8") }];
  });
}

describe("a theme changes paint, never size", () => {
  test("no theme rule in frontend/src sets anything but paint", () => {
    const result = findings(stylesheets(SRC));
    // Guard against a scanner or selector change that finds nothing and passes.
    expect(result.themeDeclarations).toBeGreaterThan(50);
    expect(result.bad).toEqual([]);
  });

  const dark = (body: string) => `:root[data-theme="dark"] .x { ${body} }`;
  const bad: [string, string][] = [
    ["a padding", dark("padding: 4px;")],
    ["a font size", dark("font-size: 14px;")],
    ["a size token", dark("--card-pad: 12px;")],
    [
      "an alias to a size token",
      `:root { --space-4: 16px; } ${dark("--card-pad: var(--space-4);")}`,
    ],
    ["an unresolved alias", dark("--card-ink: var(--nowhere);")],
    ["an unlisted percentage", dark("--card-mix: 40%;")],
    ["a border-like token", dark("--card-edge: 2px solid var(--app-accent);")],
    ["a two-length size token", dark("--card-pad: 8px 12px;")],
    ["a four-length size token", dark("--card-pad: 8px 12px 8px 12px;")],
    ["a size list inside a shadow list", dark("--card-pad: inset 8px 12px, 0 0 red;")],
    ["a size list beside an image", dark("--card-art: url(a.png) 8px 8px;")],
    [
      "a size list whose colour slot is a size",
      `:root { --space-4: 16px; } ${dark("--card-pad: 8px 12px var(--space-4);")}`,
    ],
    ["a calc", dark("--card-pad: calc(8px + 4px);")],
    ["a gradient followed by a size", dark("--card-art: linear-gradient(red, blue) 0 0 / 8px;")],
    ["a border shorthand", dark("border: 1px solid red;")],
    ["an outline width", dark("outline-width: 2px;")],
    ["upper-case units", dark("--card-pad: 8PX 12PX;")],
    ["an upper-case property", dark("PADDING: 4px;")],
    ["an upper-case theme attribute", ':root[DATA-THEME="dark"] .x { width: 1px; }'],
    [
      "a media query nested in a theme rule",
      ':root[data-theme="dark"] { @media (min-width: 800px) { .x { gap: 2px; } } }',
    ],
    ["an unspaced size in the background shorthand", dark("background: url(a.png) center/cover;")],
    ["a background size", dark("background-size: cover;")],
    ["a size in the background shorthand", dark("background: url(a.png) center / cover;")],
    ["a rule inside a media query", `@media (min-width: 800px) { ${dark("margin: 0;")} }`],
    ["a colour-scheme query", "@media (prefers-color-scheme: dark) { .x { width: 1px; } }"],
    ["a nested rule", ':root[data-theme="light"] { .x { height: 2px; } }'],
  ];
  test.each(bad)("reports %s", (_name, css) => {
    expect(findings([{ file: "a.css", css }]).bad).toHaveLength(1);
  });

  test("accepts colours, gradients, shadows and aliases of them", () => {
    const css = `:root { --ink: #111; } ${dark(
      "color: red; border-top-color: blue; --a: var(--ink); --b: 0 1px 2px rgba(0, 0, 0, 0.2), inset 0 0 0 1px var(--ink); --c: linear-gradient(red, blue);",
    )}`;
    expect(findings([{ file: "a.css", css }]).bad).toEqual([]);
  });
});
