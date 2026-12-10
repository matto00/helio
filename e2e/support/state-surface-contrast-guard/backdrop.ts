import { type Locator } from "@playwright/test";
import { type StateVerdict } from "../stateContrast.mjs";

export interface Backdrop {
  layers: { bg: string }[];
  resolved: boolean;
}

export interface Snapshot {
  ownBg: string;
  afterBg: string;
  beforeBg: string;
  boxShadow: string;
  borderColor: string;
  outlineColor: string;
}

export async function readBackdrop(locator: Locator): Promise<Backdrop> {
  return locator.evaluate((el) => {
    const layers: { bg: string }[] = [];
    let node: Element | null = el.parentElement;
    let resolved = false;
    let guard = 0;
    while (node && guard < 64) {
      guard++;
      const style = window.getComputedStyle(node);
      if (style.opacity !== "" && parseFloat(style.opacity) < 1) {
        return { layers, resolved: false };
      }
      // evaluation-2.md cycle 3 — only bail to "unresolved" when this
      // ancestor's OWN background-color is itself non-transparent (a real
      // gradient/photo painted with an opaque-ish base, where compositing
      // genuinely is ill-defined). `<main class="app-content">` (every
      // route) carries `theme.css`'s neutral canvas dot-field texture
      // (`background-image: radial-gradient(rgba(...,0.07) 1px, ...)`) on
      // a fully TRANSPARENT `background-color` — confirmed live. That
      // layer contributes nothing opaque of its own; the walk must
      // continue past it to the real solid colour beneath (`--app-bg` on
      // an ancestor further up), or it silently reports "unresolved" for
      // EVERY element on EVERY route (this is what hid evaluation-2.md
      // CR6's `.source-list-table__row` regression: it measured
      // "unresolved", not "fail", so the guard never surfaced it at all).
      const bgColorHere = style.backgroundColor;
      const hasOpaqueishColor =
        bgColorHere && bgColorHere !== "rgba(0, 0, 0, 0)" && bgColorHere !== "transparent";
      if (style.backgroundImage && style.backgroundImage !== "none" && hasOpaqueishColor) {
        return { layers, resolved: false };
      }
      const bg = style.backgroundColor;
      if (bg && bg !== "rgba(0, 0, 0, 0)" && bg !== "transparent") {
        layers.push({ bg });
        if (/^rgb\(/.test(bg.trim())) {
          resolved = true;
          break;
        }
      }
      node = node.parentElement;
    }
    return { layers, resolved };
  });
}

export async function readSnapshot(locator: Locator): Promise<Snapshot> {
  return locator.evaluate((el) => {
    const own = window.getComputedStyle(el);
    const after = window.getComputedStyle(el, "::after");
    const before = window.getComputedStyle(el, "::before");
    return {
      ownBg: own.backgroundColor,
      afterBg: after.backgroundColor,
      beforeBg: before.backgroundColor,
      boxShadow: own.boxShadow,
      borderColor: own.borderColor,
      outlineColor: own.outlineColor,
    };
  });
}

export function describeElement(el: {
  tag: string;
  role: string | null;
  text: string;
  index: number;
  className: string;
  ariaLabel: string | null;
  current?: boolean;
}) {
  // evaluation-1.md CR5 — the bracketed token is the STABLE-IDENTITY one
  // exemptions match on, never `#index` (which shifts if any element
  // upstream in DOM order is added/removed and would silently exempt a
  // different, unrelated element next time this file is touched). Always
  // the first CSS class, not aria-label: a family of same-class buttons
  // (e.g. the 8 accent-picker swatches, each with its own colour-name
  // aria-label) needs ONE matchable identity across the whole family, which
  // only the shared class gives; aria-label is still carried in the
  // description text for human debugging, just not as the match key.
  const identity = el.className.split(/\s+/).filter(Boolean)[0] ?? "n/a";
  const ariaSuffix = el.ariaLabel ? ` aria="${el.ariaLabel}"` : "";
  const currentSuffix = el.current ? " [current]" : "";
  return `${el.tag}${el.role ? `[role=${el.role}]` : ""} "${el.text}"${ariaSuffix} [${identity}]${currentSuffix} (#${el.index})`;
}

// HEL-520 task 2.6a-i: `forceFocusVisible` moved to
// `e2e/support/forceFocusVisible.ts` (was module-local here and unexported,
// so the new AC2 focus-presence sweep couldn't reuse it without a copy).
// This file now imports it; behaviour is unchanged (see the extracted
// module's own doc comment for the CDP mechanism and rationale). Re-run of
// this CI-gated spec after the extraction is recorded in files-modified.md.

export interface ElementResult {
  view: string;
  theme: string;
  desc: string;
  forced: "hover" | "focus";
  verdict: StateVerdict;
  ratio: number | null;
}

export interface CandidateInfo {
  locator: Locator;
  tag: string;
  role: string | null;
  text: string;
  index: number;
  className: string;
  ariaLabel: string | null;
  /** aria-selected="true" or a real aria-current: the control marking where the user already is. */
  current?: boolean;
  docId: string | null;
}

export const DOC_ID_ATTR = "data-hel866-doc-id";
