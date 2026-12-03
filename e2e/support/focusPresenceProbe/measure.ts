import { classifyState, compositeStack, parseColor } from "../stateContrast.mjs";
import {
  type EvaluableHandle,
  FOCUS_NONTEXT_CONTRAST_THRESHOLD,
  type IndicatorSnapshot,
} from "./types";
import {
  type AncestorBox,
  parseHaloColor,
  parseHaloSpread,
  readAncestorClipBoxes,
  readIndicatorSnapshot,
} from "./readers";
import { readBackdrop } from "./backdrop";

// CR3 (evaluation-1.md) — "occluded" removed: it was a dead, unreachable
// member (no producer — see the module comment above explaining why
// occlusion detection itself was never shipped). A Verdict this guard
// cannot ever produce is a false claim of coverage, not documentation.
export type Verdict = "pass" | "fail" | "clipped" | "no-indicator" | "unresolved-backdrop";

export interface Finding {
  view: string;
  theme: string;
  desc: string;
  verdict: Verdict;
  detail: string;
}

/** Runs the forced-state read through to a final `Finding` for one
 *  already real-focused-and-CDP-forced element. MUST be called while the
 *  element is still focused (the caller clears focus in a `finally` after
 *  this returns) — every measurement here (the forced snapshot, ancestor
 *  clip boxes, backdrop walk) reads the currently-revealed DOM state,
 *  which an ancestor `:focus-within` reveal rule depends on. */
export async function measureOneElement(
  handle: EvaluableHandle,
  base: IndicatorSnapshot,
  viewName: string,
  theme: string,
  desc: string,
): Promise<Finding> {
  const forced = await readIndicatorSnapshot(handle);

  const outlineChanged =
    forced.raw.outlineStyle !== "none" &&
    forced.raw.outlineWidth > 0 &&
    (forced.raw.outlineColor !== base.raw.outlineColor ||
      forced.raw.outlineStyle !== base.raw.outlineStyle ||
      forced.raw.outlineWidth !== base.raw.outlineWidth);
  const shadowChanged = forced.raw.boxShadow !== base.raw.boxShadow;
  const borderChanged = forced.raw.borderColor !== base.raw.borderColor;
  const bgChanged = forced.raw.backgroundColor !== base.raw.backgroundColor;

  if (!outlineChanged && !shadowChanged && !borderChanged && !bgChanged) {
    return {
      view: viewName,
      theme,
      desc,
      verdict: "no-indicator",
      detail: "no outline/box-shadow/border/background channel changed under forced focus-visible",
    };
  }

  // evaluation-2.md CR-A — ANY-CHANGED-CHANNEL rule, not precedence. The
  // precedence rule this replaced (`outline > box-shadow > border`) graded
  // exactly one channel per element: `.ui-input`'s shared rule sets
  // `outline: none` PLUS a real, contrast-derived `border-color` PLUS a
  // deliberately decorative `box-shadow` halo — outline is always "none"
  // there, so precedence fell through to the halo and never measured the
  // border, the channel actually carrying the conforming indicator.
  // Measured live: the border alone clears the 3:1 floor (4.96 dark /
  // 3.48 light) while the halo alone does not (1.14 / 1.08) — the exact
  // ratios `KNOWN_RESIDUAL_RATIOS` used to name as an accepted residual,
  // which that finding retracts (see files-modified.md). The corrected
  // rule collects EVERY channel that changed, measures each independently
  // (each with its own ring band / clip check, since only outline and
  // box-shadow extend outward), and passes if ANY channel clears the
  // floor — reporting that channel's ratio. Deliberately NOT "prefer
  // border over box-shadow" instead: that is the same single-channel bug
  // pointed the other way, and would misgrade a site where the shadow (not
  // the border) is the real, only conforming indicator.
  //
  // evaluation-3.md — LATENT, MEASURED, CONSCIOUSLY ACCEPTED HOLE (not a
  // fix; documented so a future reader doesn't rediscover it as new).
  // Each candidate is graded on its channel's ABSOLUTE contrast against
  // the backdrop, not the MAGNITUDE of its change from rest — so, in
  // principle, a 1/255 background shift on an already-high-contrast
  // element could be credited as a passing "indicator" it never actually
  // presented. This is inherited unchanged from the old precedence rule's
  // final `else` branch (the background fallback), not introduced by the
  // any-channel change. The evaluator swept 50 focusable elements across
  // `/` and `/settings` and found the live distribution of which channel
  // changed: outline 47, box-shadow 11, border 3, background 2, none 0 —
  // and ZERO elements were rescued only by a border or background
  // candidate (every element that changed a border or background also
  // changed an outline or box-shadow — the sweep recorded which channels
  // CHANGED, not which candidates passed). Measured at zero exposure
  // today; owned by HEL-1063 if extending coverage changes that; left
  // unaddressed as a known, named gap rather than fixed reflexively or
  // silently left undiscovered.
  interface Candidate {
    label: string;
    bandExpand: number;
    channelColor: string;
  }
  const candidates: Candidate[] = [];
  const parseErrors: string[] = [];

  if (outlineChanged) {
    // Outline geometry: the ring's outer edge sits at `border edge +
    // outlineOffset + outlineWidth`; its outward reach past the border
    // edge is therefore `outlineWidth + outlineOffset`, clamped at 0 for
    // a negative offset large enough to pull the whole ring inside the
    // box (e.g. offset=-2/width=2 -- DESIGN.md §8's own flush-fitting-
    // child carve-out -- reaches 0, not `outlineWidth`). Confirmed live:
    // the earlier `outlineWidth + Math.max(outlineOffset, 0)` form
    // overstated this case's reach as 2px instead of 0px, producing a
    // false "clipped" 2px past a container's exact edge for a button
    // using exactly that carve-out (regression harness Case B).
    candidates.push({
      label: "outline",
      bandExpand: Math.max(0, forced.raw.outlineWidth + forced.raw.outlineOffset),
      channelColor: forced.raw.outlineColor,
    });
  }
  if (shadowChanged) {
    const spread = parseHaloSpread(forced.raw.boxShadow);
    if (spread === null) {
      parseErrors.push(
        `unrecognized box-shadow shape for spread extraction: "${forced.raw.boxShadow}"`,
      );
    } else {
      candidates.push({
        label: "box-shadow",
        bandExpand: spread,
        channelColor: parseHaloColor(forced.raw.boxShadow) ?? forced.raw.borderColor,
      });
    }
  }
  if (borderChanged) {
    candidates.push({ label: "border", bandExpand: 0, channelColor: forced.raw.borderColor });
  }
  if (bgChanged) {
    candidates.push({
      label: "background",
      bandExpand: 0,
      channelColor: forced.raw.backgroundColor,
    });
  }

  if (candidates.length === 0) {
    // Every changed channel failed to parse (e.g. only an unrecognized
    // box-shadow shape changed) — unresolved, not silently "no-indicator".
    return {
      view: viewName,
      theme,
      desc,
      verdict: "unresolved-backdrop",
      detail: parseErrors.join("; ") || "no measurable channel changed",
    };
  }

  // The FORCED rect, not `base.rect`: an element revealed by an ancestor
  // `:focus-within` rule (see the caller's comment) changes size between
  // rest and focused (e.g. 1x1 -> 24x24), and each candidate's ring band
  // must be positioned against where it actually paints while focused.
  const elementBox = forced.rect;
  let ancestorBoxesCache: AncestorBox[] | null = null;
  async function isClipped(bandExpand: number): Promise<string | null> {
    if (bandExpand === 0) return null; // painted at the element's own edge — nothing to clip
    if (ancestorBoxesCache === null) {
      ancestorBoxesCache = await readAncestorClipBoxes(handle);
    }
    const band = {
      left: elementBox.left - bandExpand,
      top: elementBox.top - bandExpand,
      right: elementBox.right + bandExpand,
      bottom: elementBox.bottom + bandExpand,
    };
    for (const a of ancestorBoxesCache) {
      if (a.clipsX && (band.left < a.left || band.right > a.right)) {
        return `clipped on X by ancestor box [${a.left.toFixed(1)},${a.right.toFixed(1)}]`;
      }
      if (a.clipsY && (band.top < a.top || band.bottom > a.bottom)) {
        return `clipped on Y by ancestor box [${a.top.toFixed(1)},${a.bottom.toFixed(1)}]`;
      }
    }
    return null;
  }

  // Contrast (D1c): compose the backdrop and each candidate channel's
  // colour, classify with stateKind: "focus" so an outline/border/shadow-
  // only channel is ratio-enforced rather than deferred. Computed once
  // and reused across candidates (the backdrop doesn't vary per channel).
  const backdrop = await readBackdrop(handle);
  if (!backdrop.resolved) {
    return {
      view: viewName,
      theme,
      desc,
      verdict: "unresolved-backdrop",
      detail: "ancestor walk never reached a fully opaque rgb() background",
    };
  }
  const backdropLayers = backdrop.layers.map((l) => parseColor(l.bg));
  const backdropOpaque = compositeStack(backdropLayers);

  let bestRatio: number | null = null;
  let bestPassed = false;
  const clippedLabels: string[] = [];
  const unresolvedDetails: string[] = [...parseErrors];

  for (const candidate of candidates) {
    const clipReason = await isClipped(candidate.bandExpand);
    if (clipReason) {
      clippedLabels.push(`${candidate.label}: ${clipReason}`);
      continue;
    }
    let indicatorOpaque;
    try {
      indicatorOpaque = compositeStack([parseColor(candidate.channelColor), backdropOpaque]);
    } catch {
      unresolvedDetails.push(
        `could not parse ${candidate.label} colour "${candidate.channelColor}"`,
      );
      continue;
    }
    const { verdict: classified, ratio } = classifyState({
      backgroundChanged: false,
      otherChannelChanged: true,
      backdrop: backdropOpaque,
      stateColor: indicatorOpaque,
      stateKind: "focus",
      threshold: FOCUS_NONTEXT_CONTRAST_THRESHOLD,
    });
    if (ratio !== null && (bestRatio === null || ratio > bestRatio)) {
      bestRatio = ratio;
    }
    if (classified === "pass") {
      bestPassed = true;
    }
  }

  if (bestRatio !== null) {
    return {
      view: viewName,
      theme,
      desc,
      verdict: bestPassed ? "pass" : "fail",
      detail: `ratio=${bestRatio}`,
    };
  }

  // No candidate produced a ratio: every changed channel was either
  // clipped or unparseable. Clipping takes priority in the report — it is
  // the more specific, actionable finding.
  if (clippedLabels.length > 0) {
    return { view: viewName, theme, desc, verdict: "clipped", detail: clippedLabels.join("; ") };
  }
  return {
    view: viewName,
    theme,
    desc,
    verdict: "unresolved-backdrop",
    detail: unresolvedDetails.join("; ") || "no channel produced a measurable ratio",
  };
}
