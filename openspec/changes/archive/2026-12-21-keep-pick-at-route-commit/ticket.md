# HEL-2206: Picking a dashboard in the list sometimes doesn't switch to it (suspected race since HEL-2185)

## Description

An e2e test picks a dashboard in the Dashboards list with the keyboard, and sometimes the pick doesn't take: the row is still not selected 5 seconds later. It failed on main after HEL-578 merged, and once on the HEL-527 pull request, where it passed on a re-run.

Why this may be a real bug and not just a flaky test: HEL-2185 changed what happens on this action (every pick now also moves the URL). Both failures we know of came after it merged. If the pick can be lost or undone, a user could click a dashboard and stay on the old one. This is suspected, not proven, and HEL-2185 is not in a release yet. Settle it before the next release.

## Acceptance criteria

- The cause is known and shown with a reproduction, for example by slowing or reordering the page's requests.
- If the product loses the pick, it is fixed, with a test that fails on today's code. Check the other pickers HEL-2185 covers too.
- If only the test is at fault, it is fixed without a longer timeout or a retry.

## Agent notes

- `e2e/hel2079-move-focus-lists.spec.ts:131` "dashboards list: a pick into a collapsed folder focuses that folder's header toggle", failing at line 148: `expect(other).toHaveAttribute("aria-pressed", "true")` received `"false"` on all 9 polls. The failure is before the move-to-folder part.
- Main run 50773124978, attempt 1, job 156680484576 (d8f5cd794).
- Suspects, not checked: `useRouteFollowsSelection.ts`, `useBareRouteRedirect.ts`, `resourceNavigation.ts` (572f9d54a).
- Confirm whether this test ever failed before 572f9d54a.

## Driver constraints

- Keep HEL-2185's accepted behaviour: one history entry per pick, Back and reload agree with the screen, the grid stays mounted on the bare /dashboards redirect, the first-run landing unchanged, and the sidebar "Dashboards" link does not flush staged edits (owner ruling).
- Cover every picker HEL-2185 covers: phone title sheet, Dashboards list, breadcrumb picker, palette, tab strip.
- Run every e2e spec that exercises dashboard selection or routing, chosen by body and shared helpers, not by file name.
