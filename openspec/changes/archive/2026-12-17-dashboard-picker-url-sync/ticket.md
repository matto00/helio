# HEL-2185: Picking a dashboard from the phone title sheet or the Dashboards list doesn't change the URL

## Description

When you pick dashboard B from the phone title sheet ("Switch dashboards") or from the Dashboards list in landscape
or on desktop, the page shows B but the URL stays on dashboard A. No history entry is pushed, so Back skips B, and a
reload or a copied link opens A.

The phone chip row does navigate, so the entry points disagree.

**Repro:** sign in, open `/dashboards/<A>` at 412x915, tap the title, then tap B in the sheet. At 915x412 or
1280x800, click B in the left Dashboards list instead. Found in HEL-450's emulation run (Pixel 7, Chromium 140,
production build).

**Design note:** `DashboardRoute.tsx` (HEL-1209) says selection stays Redux-only on purpose. Fixing this is a
routing-design change, not a one-line fix. Decide whether every picker navigates.

origin_kind: followup
origin_ticket: HEL-450

## Acceptance Criteria

- Picking dashboard B from the phone title sheet (412x915) or the Dashboards list (915x412, 1280x800) while on
  `/dashboards/<A>` leaves the URL at `/dashboards/<B>` and pushes a history entry, as the phone chip row already
  does.
- Browser Back then returns to `/dashboards/<A>` showing A.
- A reload (or a copied link) of the resulting URL opens B.
- Every other surface that changes the shown dashboard by a user pick is enumerated and agrees with the URL (see
  proposal.md); the HEL-1209 first-run flow (CSV drop / template landing at `/dashboards/<id>` with its refine bar)
  keeps working.
- An e2e at phone (title sheet) and desktop (list) asserts the URL, Back, and reload; it is red on main first.

## Agent notes (from the driver brief, verified by the orchestrator)

- Verified on main cad3fc26e: `usePickerSelection.ts:114` and `DashboardListRow.tsx:127` dispatch
  `setSelectedDashboardId` with no navigate; `DashboardChipRow.tsx:110-114` dispatches and navigates (push).
- The HEL-1209 "Redux-only" note records a pre-existing fact from before `/dashboards/:id` existed (its design.md
  Context: "selected dashboard is Redux-only"), plus one real rule: `DashboardRoute` must not re-select its route id
  on every selection change (it would fight the pickers). That rule is kept.
