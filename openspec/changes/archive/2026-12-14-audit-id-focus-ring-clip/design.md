## Context

`.audit-event-table__scroll` (`frontend/src/features/audit/ui/AuditEventTable.css`) is an `overflow: auto` box with a
1 px border, `max-height: 480px` and a sticky header row. The table inside is `width: max(100%, 54rem)`, so at 390 px
it scrolls horizontally. `.audit-event-table__id` (a resource id in column 2, or an actor token id in column 3) is a
tab stop: `display: block; width: fit-content; max-width: 100%` (HEL-2100), ellipsised at rest, un-clipped and wrapped
inside its cell on `:focus`, and given the shared ring on `:focus-visible` (`outline: var(--app-focus-ring)` = 2 px,
`outline-offset: 2px`). The ring therefore paints 4 px outside the id's border box on every side. An `overflow: auto`
box clips descendants' outlines at its padding box. The cell (`td`) has `--space-3` horizontal padding and does not
clip. Both ids are rendered by one component, `IdText` in `frontend/src/features/audit/ui/AuditEventTable.tsx`.

**Probe result (cycle 1, 390x844, light, real forward Tab; evidence
`.concertino/runs/HEL-2125/evidence/.concertino/scratch/HEL-2125/probe-findings.txt`).** The first hypothesis (focus
scrolling aligns the id's border box flush with the scroll box edge and clips the ring's outer 4 px, fixable by
`scroll-margin`) is **refuted**:

- The long resource id (column 2) is NOT clipped on current code: after Tab, its whole ring is inside the scroll box
  (per-edge margins 24-177 px inside).
- The actor token id (column 3) IS clipped, by 81.3 px on the right: when Tab reaches it, it is only partly visible
  (a ~20 px slice), and Chromium does not focus-scroll a partly visible target at all (`scrollLeft` stays 115). So the
  id's box itself, not only its ring, is mostly outside the scroll box.
- `scroll-margin` (4 px, 24 px, on `:focus`) and a small `scroll-padding` have no effect, because no focus scroll
  happens. Only a `scroll-padding` larger than the visible slice (40 px) triggered a scroll, which is not a dependable
  fix.

Owner ruling (2026-12-14, escalation `HEL-2125-1797247342393-e98df4`, answer `rescope-js-scrollintoview`): keep the
scope to the audit table, but cover EVERY focusable id in it (resource id, actor token id, any other), and fix with an
explicit scroll on focus plus a token-based scroll margin.

## Goals / Non-Goals

**Goals:** at 390 px, in both themes, every keyboard-focused id's whole ring (the actor token id included) is inside
the scroll box's visible client area and below the sticky header; a guard proves it, red first on the actor token id;
1280 px layout unchanged (measured before and after); the shared ring token and offset stay as they are.

**Non-Goals:** changing the ring's colour, width or offset globally; changing column widths, hover underline,
ellipsis or focus-reveal behaviour; other tables; a shared "scroll focused descendant into view" hook (the audit table
is the only scroll box in scope).

## Decisions

1. **Re-probe before the fix.** On the merged-up branch, in the running app (lane DB, `start-servers.sh`), at 390x844
   in **light and dark**, after a real forward Tab, record for the long resource id AND the actor token id (and any
   other focusable id the table renders; enumerate them from `AuditEventTable.tsx`, today only `IdText` x2): the
   scroll box client rect, the sticky header's bottom, the id's border box, the ring rect (border box inflated by the
   computed `outline-width + outline-offset`), `scrollLeft`/`scrollTop`, and the per-edge clip. **Vertical / sticky
   header case (design round 2, skeptic item 1):** seed enough rows that the 480 px scroll box overflows vertically,
   scroll it down so an id sits above the scrollport, then Shift+Tab onto that id and measure the ring's top against
   the sticky header's bottom, on current code AND with the `onFocus` scroll plus `scroll-margin` but WITHOUT any
   `scroll-padding-top` (a scratch edit, reverted, not committed). With the handler, `block: "nearest"` may land the
   target at the scrollport's top edge + 8 px, i.e. under the ~30 px header, and Chromium's own later focus scroll then
   sees it as visible. Also Tab into a row the header partly covers. Confirm cycle 1's findings hold in dark (expected: same
   geometry, theme changes colours only) and on the long id. If the actor token id no longer clips on current code,
   stop and report (do not engineer a red).
2. **Fix: scroll the focused id into view explicitly, plus a token scroll margin.**
   - In `IdText`, an `onFocus` handler calls
     `event.currentTarget.scrollIntoView?.({ block: "nearest", inline: "nearest" })` (the optional call because jsdom
     has no `scrollIntoView`; same idiom as `OutputPicker.tsx`/`DashboardTabBar.tsx`). `nearest` scrolls only when the
     target is not fully in view, and by the minimum needed, so an already-visible id (the long resource id) does not
     move. Default `behavior` (instant), so there is no motion to gate for `prefers-reduced-motion`.
   - It runs on every focus, not only `:focus-visible`: a pointer click lands on a visible part of the id and
     `nearest` then reveals the rest, which is harmless. The executor states whether it gated on `:focus-visible` and
     why, if it does.
   - CSS on `.audit-event-table__id`: `scroll-margin: var(--space-2)` (8 px; `scrollIntoView` honours
     `scroll-margin`), commented as the ring's 4 px reach (2 px ring + 2 px offset) plus breathing room, so the RING,
     not only the border box, comes into view. Not a raw px value.
   - **`scroll-padding-top`, decided by Decision 1's vertical measurement, not assumed.** If the ring lands under the
     sticky header with the handler and no padding, add `scroll-padding-top` on `.audit-event-table__scroll` equal to
     the header's height plus the ring's 4 px reach (measured: the height alone left step 9's ring 4 px under the
     header) (a token if one matches, else a commented `calc()` from the header's padding + line height;
     never a bare px), so `nearest` stops below the header. If the measurement shows no overlap, no padding is added
     and the executor quotes the numbers. `scroll-padding`/`scroll-margin` change no layout, so 1280 px geometry
     cannot move.
   - Order: the `:focus` rule widens the id (un-clip + wrap) before the focus event's handler runs layout, so
     `scrollIntoView` measures the focused size. The probe confirms this (ring inside after the scroll, not before).
   - Nothing else changes: the shared ring token, offset, ellipsis, hover underline and column widths stay.
3. **Guard: `e2e/hel2125-audit-id-focus-ring.spec.ts`** (exists untracked from cycle 1, 185 lines; keep it under
   ~400). Own fresh user, minimal seed (register, then a direct `audit_events` insert with `DATABASE_URL` exported, as
   HEL-2075 does): one row with the 110-character long resource id, one row whose actor token id sits in column 3
   (the clipping case). At 390x844, for each theme (`HEL2125_THEME=dark` like HEL-2075, or both in one test if cheap):
   - For EACH focusable id in the table (the long resource id and the actor token id at minimum), reach it by a real
     forward **Tab** from a known preceding element (record the path), assert `el.matches(':focus-visible')`, then
     compute the ring rect in the page and assert its four edges lie inside the scroll box's client rect and its top
     at or below the sticky header's bottom (0.5 px tolerance). Message: "the focused id's whole focus ring is inside
     the audit scroll box". Log per-edge numbers per id.
   - **Vertical / sticky header case** (design round 2, skeptic item 1): the seed also inserts enough filler rows (by
     the same direct insert, same user) that the scroll box overflows vertically. The test scrolls the box down so an
     id sits above the scrollport, Shift+Tabs onto it, and asserts the ring's top is at or below the sticky header's
     bottom (plus the other three edges). It is labelled per Decision 1's measurement: "red-on-fix-without-padding" if
     the handler without `scroll-padding-top` put the ring under the header, otherwise "guard".
   - **Visible id does not move** (spec scenario): at 390 px, the long resource id's focus asserts `scrollLeft` and
     `scrollTop` are unchanged across the Tab (its probe margins of 24 px or more exceed the 8 px scroll margin).
   - **Red on current code on the actor token id** (the long resource id is expected green on current code, and is
     kept as a regression check, labelled as a guard and not as the red). Commit the raw runner stdout verbatim as
     `evidence/red-run.txt` (written with the Write tool), plus the spec, before any fix code.
   - Mutations after the fix, each shown failing by the guard's message and then restored: (a) remove the `onFocus`
     scroll; (b) remove the `scroll-margin` (expected: the ring's outer px clipped again, proving the margin is
     load-bearing; if it does NOT fail, the margin is not needed at this geometry; say so and keep or drop it with a
     reason); (c) widen the ring (`outline-offset: 12px` on the id) to show the assertion tracks the computed ring;
     (d) if `scroll-padding-top` was added, remove it and show the vertical/header test fail. Also confirm by hand that
     a double-click still selects the id's text after a pointer focus scrolls it (non-blocking, noted in evidence).
   - A 1280x800 test in the same file records the table, column and id geometry (scroll box rect, each `th` width,
     each id's box) unfocused and focused, and asserts each focused ring is inside the scroll box. Before values
     (current code) in `evidence/desktop-before.txt`; after values must match within 0.5 px, in
     `evidence/desktop-after.txt`. Note: if a focused id at 1280 is fully visible, `nearest` does not scroll, so
     `scrollLeft`/`scrollTop` must also be unchanged; record them.
   - A unit test in `AuditEventTable.test.tsx` (126 lines): focusing each id calls a stubbed
     `Element.prototype.scrollIntoView` with `{ block: "nearest", inline: "nearest" }`, and focusing works with no
     `scrollIntoView` (jsdom) without throwing.
4. **Existing guards stay green:** `e2e/hel2075-audit-table-stable-widths.spec.ts` (both themes),
   `frontend/src/features/audit/ui/AuditEventTable.test.tsx`, `frontend/src/theme/focusRingTokenGuard.css.test.ts`,
   and the HEL-866 state-surface contrast guard specs that visit `/settings` (find by grep).
5. **DESIGN.md:** add one sentence to the audit-table truncated-value paragraph (the HEL-2075/HEL-2100 one): a
   focusable value inside a horizontally scrolling box scrolls itself into view on focus
   (`scrollIntoView({block: "nearest", inline: "nearest"})`) with a `scroll-margin` covering the ring, because Chromium
   does not focus-scroll a partly visible target.

## Risks / Trade-offs

- `scrollIntoView` scrolls every scrollable ancestor, including the page. With `nearest` the page moves only if the
  id is off the page's viewport, which Tab already does natively; the probe records `window.scrollY` before/after
  focus to confirm the page does not jump at 390 px.
- A pointer click on a partly visible id now scrolls it into view. This is consistent with the focus-reveal (the id
  already widens on click focus) and is not a layout change.
- Sticky header overlap at the top row is a second clip path; the probe decides, the guard covers it either way.
- Shared Playwright MCP browser: other lanes may use it; check the page is on this lane's dev port before measuring.
