import fs from "fs";
import path from "path";
import {
  BOX_SHADOW_EXCEPTIONS,
  BORDER_RADIUS_EXCEPTIONS,
} from "./test/elevationTokenGuardCssFixtures";
import type { Pin } from "./test/elevationTokenGuardCssFixtures";

// Elevation guard for HEL-442 (box-shadow / border-radius token system).
//
// Rule (design.md D0/D1/D2/D4): a `box-shadow` declaration must reference
// one of the two elevation tokens BY NAME (`--app-shadow-card`,
// `--app-shadow-soft`), be `none`, or sit on a pinned exception. A
// `border-radius` declaration must be one of the four `--app-radius-*`
// tokens, `50%` (the circle idiom — an ALLOWED value, not an exception:
// see D1), `0`/`none`/`inherit`, or sit on a pinned exception.
//
// D0 is explicit that the shadow check must NEVER loosen to "contains any
// `var(`" — the original audit's mistake was exactly that: it scored a
// declaration clean because its COLOUR was tokenised while its GEOMETRY
// (offsets/blur/spread) was fully literal. That loosening would also make
// this file's own required RED mutation (task 2.4, arm 1) pass green.
//
// Every exception below is pinned to an EXACT file + exact declaration text
// + exact count, re-measured directly against this tree at implementation
// time (not transcribed from planning artifacts) — never a per-file or
// pattern-shaped allowance, which could never expire. See D4's fourth
// mutation arm: a per-file allowance is the one shape the first three
// mutation directions cannot catch.
//
// Parsing is multi-line-aware — several of these declarations wrap across
// lines (e.g. the two-shadow scroll-fade combined form) — a line-oriented
// grep truncates these and reports garbage (ticket.md's own audit note).
// Comments are stripped before scanning so a literal mentioned only in
// prose is never mistaken for a live declaration.

const SRC_ROOT = path.join(__dirname, "..");

function allCssFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...allCssFiles(full));
    } else if (entry.isFile() && entry.name.endsWith(".css")) {
      out.push(full);
    }
  }
  return out;
}

/** Strips /* ... *\/ comments, preserving newlines so line numbers survive. */
function stripComments(text: string): string {
  return text.replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, " "));
}

function lineAt(text: string, index: number): number {
  return text.slice(0, index).split("\n").length;
}

function normalize(decl: string): string {
  return decl.replace(/\s+/g, " ").trim();
}

interface Hit {
  file: string;
  line: number;
  declarationSnippet: string;
}

// Tracks which pins were actually matched by a real declaration in the
// tree, per property. A pin matching nothing is STALE — the declaration it
// was pinned to was edited or removed elsewhere — and must fail the guard
// rather than sit as a permanent, unexercised hole (D4's third mutation
// direction, required for BOTH families).
const usedShadowPinCounts = new Map<Pin, number>();
const usedRadiusPinCounts = new Map<Pin, number>();

function findHits(
  rel: string,
  text: string,
  declRe: RegExp,
  isAllowed: (decl: string) => boolean,
  pins: Pin[],
  usedCounts: Map<Pin, number>,
): Hit[] {
  const hits: Hit[] = [];
  let m: RegExpExecArray | null;
  while ((m = declRe.exec(text))) {
    const decl = normalize(m[0]);
    if (isAllowed(decl)) continue;

    const pin = pins.find((p) => p.file === rel && normalize(p.declaration) === decl);
    if (pin) {
      usedCounts.set(pin, (usedCounts.get(pin) ?? 0) + 1);
      continue;
    }

    hits.push({
      file: rel,
      line: lineAt(text, m.index),
      declarationSnippet: decl.slice(0, 160),
    });
  }
  return hits;
}

const BOX_SHADOW_RE = /(?<!-)\bbox-shadow\s*:\s*([\s\S]+?);/g;
const BORDER_RADIUS_RE = /(?<!-)\bborder-radius\s*:\s*([\s\S]+?);/g;

function isAllowedShadow(decl: string): boolean {
  // D0 — BY NAME, never "contains var(". A "contains any var()" rule would
  // score a declaration clean whose colour is tokenised while its geometry
  // is fully literal — exactly the original audit's mistake, and exactly
  // what would make task 2.4 arm 1's mutation pass green.
  return /var\(--app-shadow-(card|soft)\)/.test(decl) || /:\s*none\s*;?$/.test(decl);
}

function isAllowedRadius(decl: string): boolean {
  // D1 — 50% is an ALLOWED VALUE (the circle idiom), not a pinned
  // exception: pinning it would invite a future ticket to "resolve" it and
  // break the 12 live circles that depend on it.
  return (
    /var\(--app-radius-(sm|md|lg|pill)\)/.test(decl) ||
    /:\s*50%\s*;?$/.test(decl) ||
    /:\s*(0|none|inherit)\s*;?$/.test(decl)
  );
}

function scanAll(files: string[]) {
  const shadowHits: Hit[] = [];
  const radiusHits: Hit[] = [];
  for (const abs of files) {
    const rel = path.relative(SRC_ROOT, abs);
    const text = stripComments(fs.readFileSync(abs, "utf-8"));
    shadowHits.push(
      ...findHits(
        rel,
        text,
        BOX_SHADOW_RE,
        isAllowedShadow,
        BOX_SHADOW_EXCEPTIONS,
        usedShadowPinCounts,
      ),
    );
    radiusHits.push(
      ...findHits(
        rel,
        text,
        BORDER_RADIUS_RE,
        isAllowedRadius,
        BORDER_RADIUS_EXCEPTIONS,
        usedRadiusPinCounts,
      ),
    );
  }
  return { shadowHits, radiusHits };
}

describe("elevation token guard (HEL-442)", () => {
  const files = allCssFiles(SRC_ROOT);

  it("walks every CSS file in frontend/src, not an empty or truncated set", () => {
    // A hard-coded file count conflicts between lanes that each add a stylesheet, so this asserts a floor and a known file
    // instead: an empty glob, or one that stops descending into a feature folder, fails here rather than passing vacuously.
    expect(files.length).toBeGreaterThan(100);
    expect(files.some((f) => f.endsWith(path.join("liveOutput", "LiveOutputColumn.css")))).toBe(
      true,
    );
  });

  it("has zero hits in a file with no box-shadow/border-radius declarations at all", () => {
    // Proves the walk doesn't pass vacuously by never actually running its
    // regexes against real text — a file genuinely lacking both properties
    // must produce zero hits and zero pin matches.
    const emptyFile = files.find((f) => {
      const text = stripComments(fs.readFileSync(f, "utf-8"));
      return !/(?<!-)\bbox-shadow\s*:/.test(text) && !/(?<!-)\bborder-radius\s*:/.test(text);
    });
    expect(emptyFile).toBeDefined();
    if (emptyFile) {
      const rel = path.relative(SRC_ROOT, emptyFile);
      const text = stripComments(fs.readFileSync(emptyFile, "utf-8"));
      usedShadowPinCounts.clear();
      usedRadiusPinCounts.clear();
      const shadowHits = findHits(
        rel,
        text,
        BOX_SHADOW_RE,
        isAllowedShadow,
        BOX_SHADOW_EXCEPTIONS,
        usedShadowPinCounts,
      );
      const radiusHits = findHits(
        rel,
        text,
        BORDER_RADIUS_RE,
        isAllowedRadius,
        BORDER_RADIUS_EXCEPTIONS,
        usedRadiusPinCounts,
      );
      expect(shadowHits).toEqual([]);
      expect(radiusHits).toEqual([]);
    }
  });

  it("no CSS file carries a literal box-shadow or off-scale border-radius outside the pinned exceptions", () => {
    usedShadowPinCounts.clear();
    usedRadiusPinCounts.clear();
    const { shadowHits, radiusHits } = scanAll(files);
    const allHits = [...shadowHits, ...radiusHits];
    if (allHits.length > 0) {
      const report = allHits
        .map((h) => `${h.file}:${h.line} \`${h.declarationSnippet}\``)
        .join("\n");
      throw new Error(`Found ${allHits.length} unguarded declaration(s):\n${report}`);
    }
    expect(allHits).toEqual([]);
  });

  it("every pinned box-shadow exception still matches its exact pinned count (no stale shadow exceptions)", () => {
    usedShadowPinCounts.clear();
    usedRadiusPinCounts.clear();
    scanAll(files);
    for (const pin of BOX_SHADOW_EXCEPTIONS) {
      expect([`${pin.file}:${pin.declaration}`, usedShadowPinCounts.get(pin) ?? 0]).toEqual([
        `${pin.file}:${pin.declaration}`,
        pin.count,
      ]);
    }
  });

  it("every pinned border-radius exception still matches its exact pinned count (no stale radius exceptions)", () => {
    usedShadowPinCounts.clear();
    usedRadiusPinCounts.clear();
    scanAll(files);
    for (const pin of BORDER_RADIUS_EXCEPTIONS) {
      expect([`${pin.file}:${pin.declaration}`, usedRadiusPinCounts.get(pin) ?? 0]).toEqual([
        `${pin.file}:${pin.declaration}`,
        pin.count,
      ]);
    }
  });
});
