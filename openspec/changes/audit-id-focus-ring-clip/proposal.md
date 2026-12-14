## Why

The Settings audit table's resource id and actor token id are keyboard tab stops (HEL-2075) with the shared focus ring
(`outline: var(--app-focus-ring); outline-offset: 2px`, so the ring reaches 4 px outside the id's box). The table sits
in its own `overflow: auto` scroll box, and at 390 px the table (`width: max(100%, 54rem)`) is wider than that box. When
an id takes focus, the scroll box can clip its ring (reported by HEL-2100's lane for a long id). The cycle-1 probe
found the long resource id's ring is not clipped after a real Tab, but the actor token id (column 3) is clipped by
81 px: Tab reaches it while it is only partly visible, and Chromium does not focus-scroll a partly visible target.
DESIGN.md §8 requires a visible focus ring; a clipped ring fails it. Owner ruling (2026-12-14): cover every focusable
id in the audit table, fixed by an explicit scroll on focus.

## What Changes

- Re-probe at 390 px in both themes, for every focusable id (long resource id, actor token id), after a real Tab.
- The fast Playwright spec `e2e/hel2125-audit-id-focus-ring.spec.ts` (own user) Tabs to each focusable id at 390 px
  and asserts each ring's rectangle (the id's box inflated by outline width + offset) lies inside the scroll box's
  visible client area and below its sticky header. Red on current code on the actor token id, committed (raw runner
  output) before the fix; mutations prove it can fail.
- `IdText` in `frontend/src/features/audit/ui/AuditEventTable.tsx` scrolls the focused id into view
  (`scrollIntoView({ block: "nearest", inline: "nearest" })`), and `AuditEventTable.css` gives the id a token
  `scroll-margin` so the ring, not only the box, comes into view. The shared `--app-focus-ring` token and offset stay.
  Desktop (1280 px) layout is unchanged, measured before and after.
- DESIGN.md: one sentence in the audit-table truncated-value note naming the pattern.

## Capabilities

### New Capabilities

### Modified Capabilities

- `audit-events-ui`: the "Audit table layout does not depend on page contents" requirement additionally states that a
  focused id's whole focus ring is visible inside the table's scroll area.

## Impact

- `frontend/src/features/audit/ui/AuditEventTable.tsx` (an `onFocus` on `IdText`) and its unit test.
- `frontend/src/features/audit/ui/AuditEventTable.css` (a `scroll-margin`, and a `scroll-padding-top` only if the
  probe shows header overlap).
- New `e2e/hel2125-audit-id-focus-ring.spec.ts` (kept under ~400 lines; `e2e/hel2075-audit-table-stable-widths.spec.ts`
  is 358 lines and is not grown past ~400).
- `DESIGN.md` (at most one paragraph).
- No backend, schema or API change.
