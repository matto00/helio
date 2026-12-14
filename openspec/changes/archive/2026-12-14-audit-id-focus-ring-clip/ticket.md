# HEL-2125: Audit table at 390 px clips the focus ring of a long id

## Description

Found while delivering HEL-2100 (pre-existing). At 390 px, when a long id in the audit table has keyboard focus, the
table's scroll box clips the right edge of its focus ring.

## Acceptance criteria

* The whole focus ring is visible at 390 px, in both themes, measured in the running app.
* An e2e check focuses a long id at 390 px and asserts the ring is inside the scroll box, proved red on current code.
* Desktop layout is unchanged.

## Driver notes (claims to verify, not facts)

* Read HEL-2100's archived change first: `openspec/changes/archive/2026-12-13-audit-id-hover-underline-width/`.
* Fix per DESIGN.md §8 (focus ring tokens; no clipping of focus indicators); desktop layout unchanged (measure before
  and after at 1280 px).
* Red first: the e2e check is red on current code and committed before the fix, with a mutation proving it can fail.
  Keep the spec fast and give it its own user.

## Owner ruling (2026-12-14, planning escalation, answer `rescope-js-scrollintoview`)

The probe found the long resource id's ring is not clipped after a real Tab at 390 px, but the actor token id
(column 3) is clipped by 81 px, because Chromium does not focus-scroll a partly visible target. The acceptance
criteria are rescoped accordingly:

* Scope stays the audit table, but covers EVERY focusable id in it (resource id, actor token id, any other).
* Re-probe the dark theme and the long id first.
* Fix: an `onFocus` `scrollIntoView({ block: "nearest", inline: "nearest" })` in
  `frontend/src/features/audit/ui/AuditEventTable.tsx`, plus a token-based `scroll-margin` so the ring (not only the
  id's box) comes into view.
* The red e2e is on the actor token id at 390 px, committed before the fix with the raw runner output.
* Desktop layout is unchanged.
