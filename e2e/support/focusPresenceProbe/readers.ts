import { type ElementRect, type EvaluableHandle, type IndicatorSnapshot } from "./types";

/** Reads the raw indicator-relevant computed-style channels for `handle`'s
 *  element, plus its rendered box — used once unforced (base) and once
 *  with `:focus-visible` CDP-forced (forced), so presence is decided by
 *  DIFFING rendered state, never by reading a declaration in isolation
 *  (design.md D2, MISTAKES.md/HEL-1060: a bare presence read is vacuous
 *  under theme.css:449's global rule). */
export async function readIndicatorSnapshot(handle: EvaluableHandle): Promise<IndicatorSnapshot> {
  return handle.evaluate((el) => {
    const r = el.getBoundingClientRect();
    const s = window.getComputedStyle(el);
    return {
      rect: { left: r.left, top: r.top, right: r.right, bottom: r.bottom },
      raw: {
        outlineColor: s.outlineColor,
        outlineStyle: s.outlineStyle,
        outlineWidth: parseFloat(s.outlineWidth) || 0,
        outlineOffset: parseFloat(s.outlineOffset) || 0,
        boxShadow: s.boxShadow,
        borderColor: s.borderColor,
        backgroundColor: s.backgroundColor,
      },
    };
  });
}

/** Parses the spread radius out of a plain `0px 0px 0px Npx <color>` box-
 *  shadow (this app's halo convention, e.g. inputs.css's `0 0 0 3px
 *  var(--app-accent-dim)`) — returns null for `"none"` or any shape this
 *  app doesn't use (an offset/blur shadow), in which case the caller
 *  conservatively treats the ring band as unexpanded rather than guessing. */
export function parseHaloSpread(boxShadow: string): number | null {
  if (boxShadow === "none") return null;
  // Chromium's computed-style serialization is colour-first regardless of
  // source order; the colour itself takes one of the same three shapes
  // stateContrast.mjs's own parseColor documents (`rgba?(...)`, or
  // `color(srgb ...)` for a resting color-mix() result, e.g. this app's
  // --app-accent-dim/--app-error-surface halo tokens) — confirmed live
  // against inputs.css's `box-shadow: 0 0 0 3px var(--app-accent-dim)`.
  const m = boxShadow.match(/^(?:rgba?\([^)]*\)|color\([^)]*\))\s+0px\s+0px\s+0px\s+([\d.]+)px$/);
  if (m) return parseFloat(m[1]);
  return null;
}

/** Extracts the leading colour token from a box-shadow string, matching
 *  either `rgba?(...)` or `color(...)` — same two shapes `parseHaloSpread`
 *  recognizes above, kept as a separate function only because the caller
 *  needs the colour text (to hand to stateContrast.mjs's parseColor)
 *  rather than the spread number. */
export function parseHaloColor(boxShadow: string): string | null {
  const m = boxShadow.match(/^(rgba?\([^)]*\)|color\([^)]*\))\s+0px\s+0px\s+0px\s+[\d.]+px$/);
  return m ? m[1] : null;
}

export interface AncestorBox extends ElementRect {
  clipsX: boolean;
  clipsY: boolean;
}

/** Walks `el`'s ancestor chain collecting each ancestor's own clipping box
 *  (only ancestors whose computed overflow actually clips are included —
 *  design.md D2/2.3). Read inside a single `evaluate` per element to avoid
 *  N round trips. */
export async function readAncestorClipBoxes(handle: EvaluableHandle): Promise<AncestorBox[]> {
  return handle.evaluate((el) => {
    const boxes: AncestorBox[] = [];
    let node: Element | null = el.parentElement;
    let guard = 0;
    while (node && guard < 64) {
      guard++;
      const s = window.getComputedStyle(node);
      const clipsX = s.overflowX === "hidden" || s.overflowX === "clip";
      const clipsY = s.overflowY === "hidden" || s.overflowY === "clip";
      if (clipsX || clipsY) {
        const r = node.getBoundingClientRect();
        boxes.push({ left: r.left, top: r.top, right: r.right, bottom: r.bottom, clipsX, clipsY });
      }
      node = node.parentElement;
    }
    return boxes;
  });
}
