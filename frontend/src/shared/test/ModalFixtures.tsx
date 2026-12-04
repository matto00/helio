// HEL-520 skeptic-final-1.md CR1 — the stub previously only set the `open`
// attribute and never moved focus, which is NOT what a real `showModal()`
// does (it moves focus into the dialog, per the HTML spec — the first
// autofocus-eligible element, or otherwise the dialog itself). That gap
// made every restore-on-close assertion true by precondition: with focus
// never leaving the trigger while "open", `expect(document.activeElement)
// .toBe(trigger)` after close passed whether or not Modal's own restore
// effect ran at all — proven by mutation (deleting Modal.tsx's
// `previouslyFocusedRef.current?.focus()` left all tests green). The stub
// now moves focus to the dialog's first focusable descendant, mirroring
// real `showModal()` behaviour closely enough for this file's purposes —
// the existing Tab/Shift+Tab trap cases below already assumed focus starts
// inside the dialog, so this makes the file's own fixture consistent with
// itself, not just with reality.
export const DIALOG_FOCUSABLE_SELECTOR =
  'button:not([disabled]), input:not([disabled]), [href], select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';
