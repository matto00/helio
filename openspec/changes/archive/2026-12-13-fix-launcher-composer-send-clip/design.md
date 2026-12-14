## Context

See proposal.md (Why). The quick launcher (`QuickLauncherOverlay.tsx`, ⌘J) is a `Modal` size `lg`
(`.ui-modal--lg { width: min(720px, calc(100vw - 32px)) }`, `shared/ui/Modal.css`) that renders `ActiveConversationPanel`,
whose composer is `MessageComposer.tsx`. The composer's action row is
`.message-composer__actions { display: flex; justify-content: flex-end; gap: var(--space-3) }` holding, in order, the
HEL-1755 `ModelPicker` (`.model-picker { flex: 0 1 260px; min-width: 0; margin-right: auto }`, a shared `Select`), an
optional "Sending…" status, and the Send button (`.message-composer__submit`, `min-height: 44px` under the touch gate).
The row has no `flex-wrap`. The same composer renders on `/chat`.

The root cause is NOT yet confirmed (the systematic-debugging law: no fix without a probe-confirmed root cause). Candidate
causes the executor must discriminate between by measurement, not by reading CSS:
(a) a child of the action row (the `Select`'s intrinsic/min width, or the Send button's) refuses to shrink, so the row
overflows and the dialog body's overflow clips the button;
(b) the Modal body or dialog (padding, `overflow`, width at `100vw - 32px`) clips content that would otherwise fit;
(c) something else in `ActiveConversationPanel` widens the composer past the dialog body.

## Goals / Non-Goals

**Goals:** Send fully visible, ≥ 44 px tall and tappable at 375/390/768 px, both themes, in the launcher and on `/chat`;
desktop unchanged; tokens only.

**Non-Goals:** composer or model-picker redesign; any other Modal consumer's layout.

## Decisions

### D1. Reproduce and measure before fixing
At 390 px (and 375, 768) in both themes, open the launcher as a user with assistant access (non-free tier, so the
composer renders rather than the request-access state) and record: viewport width, dialog box, dialog body box and its
`overflow`/`padding`, action row box and `scrollWidth`, model-picker/`Select` box and computed `min-width`, Send box.
Name the element whose box exceeds its container and why. Record this as `measurements.md` in the change dir. The same
for `/chat` at 390 px. If the launcher does NOT clip on today's main (premise false), stop and escalate rather than
inventing a fix.

### D2. Fix at the measured cause, in the shared composer CSS by preference
The composer is shared, so a cause in the action row is fixed in `MessageComposer.css` / `ModelPicker.css`, not with a
launcher-only override; that also fixes `/chat` if it shares the defect. Preferred shape if (a) is confirmed: let the
picker shrink (`min-width: 0` on the right element) and/or let the row wrap (`flex-wrap: wrap`) so Send drops to its own
line, kept right-aligned, rather than shrinking Send below its 44 px touch target or its label. Spacing uses `--space-*`
tokens only; no one-off pixel widths or breakpoints beyond the existing touch-gate media query pattern
(`shared/ui/tapTarget.css`). If (b) is confirmed and the cause is shared `Modal.css`, the fix must be checked against the
other `lg` Modal consumers at 390 px (the "Review proposal" Modals named in Modal.css's HEL-746 comment) and noted.
Alternative rejected: hiding the model picker on phones (removes a feature the spec requires on every surface).

### D3. e2e proof, red first
New spec `e2e/hel2063-quick-launcher-send-fit.spec.ts`, kept fast (one user per test, per-test users so the /api rate
limit is not shared; no model call: the spec never sends a message, so no `ANTHROPIC_API_KEY` dependency). Viewport
390×844, both themes, launcher opened via its real trigger or ⌘J. Assertions: the Send box lies inside the dialog's
visible box AND the nearest clipping ancestor's box AND the viewport (no tolerance beyond 1 px rounding); box height ≥ 44;
`document.elementFromPoint` at the box centre is the button (or a descendant). One extra test at 1280 px asserts picker
and Send share a row (same row = vertical overlap of their boxes), guarding D2's desktop goal. `/chat` at 390 px gets one
assertion of the same containment. The red run on unchanged main is committed as `.txt` before any CSS change; a mutation
(revert the CSS fix) must turn it red again.

### D4. User tier for the e2e
The composer needs assistant access. The executor finds how existing assistant e2e specs obtain a beta/owner user (e.g. a
test helper or a DB tier grant through `e2e/support/db.cjs`) and reuses it; never a manual DB edit outside the support
helpers. DATABASE_URL/DB_USER exported for every Playwright and cleanup run (HEL-2049: no `.env` fallback).

## Risks / Trade-offs

- [The 390 px clip only appears with a particular model list or label] → measure with the models the lane backend
  actually serves; the e2e asserts geometry, so a longer label later still fails it.
- [Wrapping changes the composer's height on phones] → acceptable; screenshot both themes at 390 px for the evaluator.
- [Shared Modal CSS fix regresses other dialogs] → D2's check of other `lg` consumers.

## Planner Notes

- Self-approved: spec delta on `chat-message-composer` (behavior a user observes); no backend, schema or migration.
- Self-approved: the e2e also covers `/chat` at 390 px because the composer is shared.
