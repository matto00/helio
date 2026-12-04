import fs from "fs";
import path from "path";

export function stripComments(text: string): string {
  return text.replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, " "));
}

export function allCssFilesUnder(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...allCssFilesUnder(full));
    } else if (entry.isFile() && entry.name.endsWith(".css")) {
      out.push(full);
    }
  }
  return out;
}

// ===========================================================================
// Border/box-shadow focus-indicator guard (HEL-1050, design.md D5/D5a).
//
// PROVES: for every selector BASE (a selector with trailing pseudo-classes
// stripped) that declares `outline: none` ANYWHERE in its group of rules
// (across the whole file tree, not just the same CSS rule — D4's remedy puts
// the suppression on a base rule and the indicator in a sibling
// `:focus-visible` rule), some rule in that group whose selector carries
// `:focus-visible` declares a conforming indicator (part 1), and no
// indicator declaration in a genuine focus rule references the bare, raw
// `var(--app-accent)` (part 2). It also proves `--app-accent-strong` is not
// a conforming focus colour for at least one accent preset (Yellow), by
// evaluating buildAccentTokens' rendered --app-accent-strong rather than
// trusting a hardcoded ratio (D5a; retargeted from the theme.css fallback by HEL-1669).
//
// CANNOT PROVE:
// 1. That a colour composed at RUNTIME (inline style, JS-computed) is
//    conforming — this guard reasons about CSS text only.
// 2. That a token whose VALUE is conforming while its NAME is not would be
//    caught — it matches token references by name
//    (`var(--app-focus-ring-color)` / `var(--app-focus-ring)`), so renaming
//    a token without updating this guard defeats it.
// 3. Arbitrary runtime composition. It evaluates exactly the hex
//    `buildAccentTokens` writes for `--app-accent-strong` (D5a, HEL-1669).
// ===========================================================================

export const INDICATOR_PROPERTIES = new Set([
  "outline",
  "outline-color",
  "border-color",
  "border-top-color",
  "border-right-color",
  "border-bottom-color",
  "border-left-color",
  "box-shadow",
]);

export interface Declaration {
  property: string;
  value: string;
  selector: string; // the single (comma-split) selector this declaration's rule carries
}

export interface BorderPin {
  file: string;
  selector: string;
  count: number;
  reason: string;
  owner: string;
}

// D5/4.1b — the one required pin. `.add-source-modal__cell-input,
// .add-source-modal__cell-select` declares `outline: none` on its base rule
// with only a bare `:focus` sibling (no `:focus-visible` anywhere in the
// group), so it fails the check below. D9 forbids editing it: it is
// orphaned CSS (zero markup references — see design.md D9). HEL-1052 is
// expected to DELETE this pin, whichever way that ticket resolves — it is a
// temporary owned exception, not a permanent hole.
// NOTE: task 4.1a's own instruction ("split comma-separated selector lists
// BEFORE normalising") means `.add-source-modal__cell-input,
// .add-source-modal__cell-select` becomes TWO independent base groups, not
// one joined base — splitting is what makes `inputs.css:36-38`'s
// three-selector list (three UNRELATED component classes) attribute
// correctly, and the same splitting is what turns this pair into two
// groups. Pinning both, rather than a single joined-text pin, is the direct
// mechanical consequence of that same splitting requirement — not a
// deviation from D9's reasoning, which names the whole comma-list rule, not
// a specific one of its two selectors.
export const BORDER_INDICATOR_PINS: BorderPin[] = [
  {
    file: "features/sources/ui/AddSourceModal.css",
    selector: ".add-source-modal__cell-input",
    count: 1,
    reason: "orphaned CSS, zero markup references (D9)",
    owner: "HEL-1052",
  },
  {
    file: "features/sources/ui/AddSourceModal.css",
    selector: ".add-source-modal__cell-select",
    count: 1,
    reason: "orphaned CSS, zero markup references (D9)",
    owner: "HEL-1052",
  },
];

/** Splits a rule's raw selector list on top-level commas (none of the
 * selectors touched by this guard use commas inside `:not(...)`, so a plain
 * split is sufficient — `inputs.css:36-38`'s three-selector list is exactly
 * the shape this exists for). */
export function splitSelectorList(raw: string): string[] {
  return raw
    .split(",")
    .map((s) => s.replace(/\s+/g, " ").trim())
    .filter((s) => s.length > 0);
}

/** Strips every `:not(...)` construct's CONTENTS (matched non-greedily, no
 * nested parens per D5/4.1a) before testing for `:focus`/`:focus-visible` —
 * NOT the base-normalised selector (that would make every rule vacuously
 * non-focus) and NOT a naive substring test on the raw selector (that would
 * admit `:hover:not(:disabled):not(:focus)`, which literally contains the
 * substring `:focus` inside a negation). */
export function isFocusRule(rawSelector: string): boolean {
  const withoutNegations = rawSelector.replace(/:not\([^()]*\)/g, "");
  return /:focus(-visible)?(?![\w-])/.test(withoutNegations);
}

/** True if the selector carries `:focus-visible` directly (used for part 1,
 * which quantifies over `:focus-visible` rules specifically, not all focus
 * rules). */
export function isFocusVisibleRule(rawSelector: string): boolean {
  return /:focus-visible(?![\w-])/.test(rawSelector);
}

/** Normalises a selector to its BASE by repeatedly stripping trailing
 * pseudo-classes (`:focus`, `:focus-visible`, `:hover`, `:disabled`,
 * `:not(...)`) — selector-base granularity per D5, so a base-rule
 * `outline: none` and its sibling `:focus-visible` indicator rule land in
 * the same group even though they are different CSS rules. */
export function selectorBase(selector: string): string {
  let s = selector.trim();
  const trailingRe = /(:hover|:focus-visible|:focus|:disabled|:not\([^()]*\))\s*$/;
  let changed = true;
  while (changed) {
    changed = false;
    const m = trailingRe.exec(s);
    if (m) {
      s = s.slice(0, m.index).trim();
      changed = true;
    }
  }
  return s;
}

/** Extracts `{selector, declarations}` rule bodies from CSS text. Regex-based
 * (matches the existing guard's style, D0's "re-derive, don't hardcode"
 * discipline) — a rule with no nested braces in its selector or body is
 * matched directly; a rule nested inside `@media { ... }` is still matched
 * on its own (the `@media` wrapper itself never satisfies the no-nested-
 * brace body constraint, so it is simply never a match target itself). */
export function extractRules(css: string): { selector: string; body: string }[] {
  const rules: { selector: string; body: string }[] = [];
  const re = /([^{}]+)\{([^{}]*)\}/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(css))) {
    const selectorText = m[1].trim();
    if (selectorText.startsWith("@")) continue; // e.g. a flattened @media prelude fragment
    rules.push({ selector: selectorText, body: m[2] });
  }
  return rules;
}

export function parseDeclarations(body: string, selector: string): Declaration[] {
  const decls: Declaration[] = [];
  for (const raw of body.split(";")) {
    const trimmed = raw.trim();
    if (!trimmed) continue;
    const idx = trimmed.indexOf(":");
    if (idx === -1) continue;
    const property = trimmed.slice(0, idx).trim().toLowerCase();
    const value = trimmed.slice(idx + 1).trim();
    decls.push({ property, value, selector });
  }
  return decls;
}

export function declarationIsBareAccent(value: string): boolean {
  return /var\(--app-accent\)/.test(value);
}

export function declarationIsConformingRing(value: string): boolean {
  return /var\(--app-focus-ring-color\)/.test(value) || /var\(--app-focus-ring\)/.test(value);
}

export function groupDeclaresOutlineNone(decls: Declaration[]): boolean {
  return decls.some((d) => d.property === "outline" && /^none$/.test(d.value.trim()));
}

export interface BorderGroupFailure {
  key: string;
  reason: string;
}

export function checkBorderIndicatorGuard(groups: Map<string, Declaration[]>): {
  failures: BorderGroupFailure[];
  pinUsage: Map<string, number>;
} {
  const failures: BorderGroupFailure[] = [];
  const pinUsage = new Map<string, number>();

  for (const [key, decls] of groups) {
    if (!groupDeclaresOutlineNone(decls)) continue;

    const [file, base] = key.split("::");

    const pin = BORDER_INDICATOR_PINS.find((p) => p.file === file && p.selector === base);

    // Part 1: some indicator declaration in a :focus-visible rule of the
    // group references the conforming ring token.
    const part1 = decls.some(
      (d) =>
        INDICATOR_PROPERTIES.has(d.property) &&
        isFocusVisibleRule(d.selector) &&
        declarationIsConformingRing(d.value),
    );

    // Part 2: no indicator declaration in a genuine focus rule (raw
    // selector, :not(...) contents stripped, THEN tested) references the
    // bare raw accent. Scoped to focus rules only — evaluating this
    // group-wide would reject PanelGrid's untouched hover rule, which this
    // change deliberately does not touch (design.md D5).
    const part2Violations = decls.filter(
      (d) =>
        INDICATOR_PROPERTIES.has(d.property) &&
        isFocusRule(d.selector) &&
        declarationIsBareAccent(d.value),
    );
    const part2 = part2Violations.length === 0;

    if (part1 && part2) continue;

    if (pin) {
      pinUsage.set(key, (pinUsage.get(key) ?? 0) + 1);
      continue;
    }

    const reasons: string[] = [];
    if (!part1) {
      reasons.push("no :focus-visible rule in the group declares a conforming indicator (part 1)");
    }
    if (!part2) {
      reasons.push(
        `focus rule(s) reference the bare raw accent: ${part2Violations
          .map((d) => `${d.selector} { ${d.property}: ${d.value} }`)
          .join("; ")} (part 2)`,
      );
    }
    failures.push({ key, reason: reasons.join("; ") });
  }

  return { failures, pinUsage };
}
