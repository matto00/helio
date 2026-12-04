import type { ReactNode } from "react";

export const DRAG_DISMISS_THRESHOLD_PX = 80;

// F-235: matches `PanelCreationModal.tsx`'s own hand-rolled focus-trap
// selector — this sheet isn't built on the native `<dialog>` `Modal`
// primitive (it's a portalled div, for the drag-to-dismiss gesture), so none
// of the trap/initial-focus/return-focus behavior `<dialog showModal>` gives
// the app's other "modal" implementations for free happens here on its own.
export const FOCUSABLE_SELECTORS =
  'button:not([disabled]), input:not([disabled]), [href], select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/** Renders a rendered icon element (e.g. a `lucide-react` icon) — mirrors
 *  `EmptyState.tsx`'s private `renderCtaIcon` (not exported, so duplicated
 *  here rather than imported), markup AND sizing: the paired CSS
 *  (`.mobile-nav-sheet__create-action-icon` / `-icon svg`) mirrors
 *  `.ui-empty-state__cta-icon` / `-icon svg` verbatim (skeptic-final-1.md
 *  CR1 — without that pairing, a lucide element's literal `width="24"
 *  height="24"` renders 2x the app's shipped CTA-icon size, since only the
 *  CSS half actually neutralises it). Used for the header create action,
 *  which is NOT an `EmptyState` CTA (design.md task 3.4: rendered as its own
 *  DESIGN.md §5 Secondary-recipe button, not an `li` of the item list) —
 *  hence the separate function and classes, not a shared import. */
export function renderCreateActionIcon(icon: ReactNode | undefined) {
  if (icon === undefined) return null;
  return (
    <span className="mobile-nav-sheet__create-action-icon" aria-hidden="true">
      {icon}
    </span>
  );
}
