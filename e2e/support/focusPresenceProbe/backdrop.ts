import { type EvaluableHandle } from "./types";

// Task 2.4 — occlusion, deliberately not shipped. A `document.
// elementsFromPoint`-based sampler (force focus, sample the ring band's
// outward extension points, check whether the topmost hit-tested element
// is `el` or an unrelated sibling) was implemented and run against the
// live app. It produced a confirmed FALSE POSITIVE: `.app-skip-link`'s
// outline ring, correctly stacked above `.app-command-bar` by z-index
// (App.css), still sampled as "100% occluded" — because neither `outline`
// nor `box-shadow` ever expands an element's HIT-TEST box; both are
// paint-only effects. `elementsFromPoint` therefore returns whatever sits
// underneath in DOM hit-test geometry at a ring-band point, regardless of
// which element's paint actually wins that pixel — it cannot distinguish
// "painted behind a sibling" (the real HEL-520 defect this check exists to
// catch) from "correctly painted on top of something unclickable" (the
// normal case for nearly every ring in this app). A sound version needs
// real paint-order resolution (z-index/stacking-context comparison, or
// pixel-level screenshot diffing), which this cycle's remaining budget
// does not cover. Reported as an incomplete task in files-modified.md, not
// silently downgraded to "found nothing" or shipped with a known-unsound
// detector.

export interface Backdrop {
  layers: { bg: string }[];
  resolved: boolean;
}

/** Same ancestor-walk-and-accumulate-alpha backdrop resolution the sibling
 *  HEL-866 guard uses (state-surface-contrast-guard-*.spec.ts's
 *  `readBackdrop`) — re-implemented here rather than imported because
 *  that function is module-local to that spec (not extracted; unlike
 *  `forceFocusVisible`, this ticket's tasks did not name it for
 *  extraction, and duplicating ~25 lines of a well-understood ancestor
 *  walk is a smaller divergence risk than adding a second export surface
 *  this cycle wasn't asked to reason through). Logic is identical; see
 *  that file's comments for the full derivation. */
export async function readBackdrop(handle: EvaluableHandle): Promise<Backdrop> {
  return handle.evaluate((el) => {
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
