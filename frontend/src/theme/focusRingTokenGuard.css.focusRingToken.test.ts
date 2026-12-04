import fs from "fs";
import path from "path";
import { stripComments, allCssFilesUnder } from "./test/focusRingTokenGuardCssFixtures";

// Focus-ring TOKEN-ADOPTION guard (HEL-1046 CR2, cycle 2).
//
// PROVES: every `outline: <value>;` colour declaration under
// `frontend/src/**/*.css` is either `var(--app-focus-ring)` (BY NAME — the
// same discipline as the elevation guard's D0, never "contains any var()"),
// `none`, or an explicitly pinned exception naming its file, exact
// declaration text, and reason. In particular this catches a component
// stylesheet hand-copying `var(--app-accent)` (or any other literal/colour)
// straight into an `outline` — exactly the cycle-1 gap: `check:tokens` only
// proves a `var(--*)` reference RESOLVES, not which token a component
// chose, and the contrast guard above reads `theme.css` only, so neither
// could see the 17 component-stylesheet sites (15 `:focus-visible`, 1 bare
// `:focus`, 1 state class — see DESIGN.md §8) that were still painting the
// raw, undarkened accent.
//
// CANNOT PROVE (two known, deliberate gaps, not silently overstated):
// 1. That a pinned exception is itself accessibility-safe — that is a
//    human/design judgement (see the `App.css:43` skip-link pin below,
//    which is a deliberate `--app-text` ring, HEL-772) recorded once here,
//    not re-derived by this guard.
// 2. **This guard matches the `outline` SHORTHAND only.** A longhand
//    `outline-color: var(--app-accent);` (or any other colour) sitting
//    alongside a compliant `outline: var(--app-focus-ring);` would not be
//    caught — CSS applies the longhand's colour on top of the shorthand's,
//    so that pairing would silently repaint the ring. Confirmed as a real
//    (if currently unexercised) gap by a live mutation during cycle 3
//    review: adding `outline-color: var(--app-accent);` next to a
//    compliant `outline: var(--app-focus-ring);` rule left this guard
//    green. Zero longhand `outline-color` declarations exist anywhere in
//    `frontend/src` at the time of writing (verified:
//    `grep -rn "outline-color\s*:" frontend/src --include=*.css` — zero
//    hits) — not widened to cover it, since a check added for a case that
//    cannot currently occur would be unfalsifiable by a real mutation. If
//    a longhand `outline-color` declaration is ever introduced, THIS
//    guard will not catch it; broadening `OUTLINE_DECL_RE` to also match
//    `outline-color` declarations is the fix at that point.
//
// Parsing is comment-stripped and multi-declaration-aware but treats each
// `outline: ...;` occurrence independently (not multi-line-aware like the
// elevation guard) — no live `outline` declaration in this tree wraps
// across lines at the time of writing; if one ever does, this regex would
// under-match it and this comment's claim would need re-checking.
interface OutlinePin {
  file: string;
  declaration: string;
  count: number;
  note: string;
}

const OUTLINE_EXCEPTIONS: OutlinePin[] = [
  {
    file: "app/App.shell.css",
    declaration: "outline: 2px solid var(--app-text);",
    count: 1,
    note: "HEL-772 — deliberate high-contrast skip-link ring, not the accent-derived ring: a position:fixed, viewport-top-anchored surface that must read clearly regardless of the chosen accent.",
  },
];

const OUTLINE_DECL_RE = /(?<!-)\boutline\s*:\s*([^;]+);/g;

function isAllowedOutline(decl: string): boolean {
  return /var\(--app-focus-ring\)/.test(decl) || /:\s*none\s*;?$/.test(decl);
}

function normalizeDecl(decl: string): string {
  return decl.replace(/\s+/g, " ").trim();
}

function scanOutlines(files: string[], usedPins: Map<OutlinePin, number>) {
  const hits: { file: string; declaration: string }[] = [];
  for (const abs of files) {
    const rel = path.relative(path.join(__dirname, ".."), abs);
    const text = stripComments(fs.readFileSync(abs, "utf-8"));
    let m: RegExpExecArray | null;
    while ((m = OUTLINE_DECL_RE.exec(text))) {
      const decl = normalizeDecl(m[0]);
      if (isAllowedOutline(decl)) continue;

      const pin = OUTLINE_EXCEPTIONS.find(
        (p) => p.file === rel && normalizeDecl(p.declaration) === decl,
      );
      if (pin) {
        usedPins.set(pin, (usedPins.get(pin) ?? 0) + 1);
        continue;
      }
      hits.push({ file: rel, declaration: decl });
    }
  }
  return hits;
}

describe("focus-ring token adoption guard (HEL-1046 CR2)", () => {
  const SRC_ROOT = path.join(__dirname, "..");
  const files = allCssFilesUnder(SRC_ROOT);

  it("finds more than one CSS file carrying a literal outline declaration (sanity: not vacuous)", () => {
    const withOutline = files.filter((f) =>
      OUTLINE_DECL_RE.test(stripComments(fs.readFileSync(f, "utf-8"))),
    );
    // OUTLINE_DECL_RE.test mutates lastIndex on a global regex — reset it
    // between calls so this count isn't silently order-dependent.
    OUTLINE_DECL_RE.lastIndex = 0;
    expect(withOutline.length).toBeGreaterThan(1);
  });

  it("every outline declaration is var(--app-focus-ring), none, or a pinned exception", () => {
    const usedPins = new Map<OutlinePin, number>();
    const hits = scanOutlines(files, usedPins);
    if (hits.length > 0) {
      const report = hits.map((h) => `${h.file}: \`${h.declaration}\``).join("\n");
      throw new Error(`Found ${hits.length} unguarded outline declaration(s):\n${report}`);
    }
    expect(hits).toEqual([]);
  });

  it("every pinned outline exception still matches its exact pinned count (no stale exceptions)", () => {
    const usedPins = new Map<OutlinePin, number>();
    scanOutlines(files, usedPins);
    for (const pin of OUTLINE_EXCEPTIONS) {
      expect([`${pin.file}:${pin.declaration}`, usedPins.get(pin) ?? 0]).toEqual([
        `${pin.file}:${pin.declaration}`,
        pin.count,
      ]);
    }
  });
});
