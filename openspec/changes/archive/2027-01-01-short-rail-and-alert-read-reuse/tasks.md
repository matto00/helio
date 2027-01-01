## Tasks

### Frontend

- [x] 1.1 Write the red jest cases for the kept inbox check (design "Tests") and save the raw red run as `red-jest.txt`; commit it before 1.2
- [x] 1.2 Add `frontend/src/features/alerts/state/lastAlertStatus.ts` (read, write, update unread, clear) with its session-reset hook
- [x] 1.3 Add `helio.lastAlertStatus` to `STORAGE_KEYS_CLEARED_BY_HOOK`
- [x] 1.4 Use it in `useAlertInboxMonitor.ts` per D3; start the first read from a cancellable timer per D4
- [x] 1.5 Write the red browser case for the rail (design "Tests") and save its raw red run as `red-rail.txt`
- [x] 1.6 Compact rail step and `flex-shrink: 0` on the logo in `AppRail.css`; `app-rail--with-expand` in `AppRail.tsx` per D1
- [x] 1.7 DESIGN.md §9 "Rail": one or two sentences on the short window; `features/alerts/README.md`: the kept check
- [x] 1.8 Hide the logo and place the highlight again per D2 (owner's answer) and extend the rail browser case; correct the sentences in DESIGN.md and `AppRail.css` that say the page still scrolls

### Tests

- [x] 2.1 `hel1628-source-sample-label` and `hel1750-actions-menu-viewport-fit` green, both files unchanged
- [x] 2.2 Count the inbox reads and charged requests of hel1628's case from a trace, before and after, with the time span of each run, and record them
- [x] 2.3 Mutations: drop the age check, the user check, the sign-out hook, `flex-shrink`, the 508 rule; each turns a named test red
- [x] 2.4 Run the spec files that open short windows or count requests: hel1756 (both), hel1762, hel2185, hel1574 rail, hel1572 tap targets, hel1585 route tour, auth-cookie-migration
- [ ] 2.5 (orchestrator, Delivery) Run `e2e-slow.yml` on the pushed branch, green before the merge; link it in the PR

## Standing Constraints

- [C1] The three failing tests and their files stay byte-identical; no request limit is raised, exempted or added.
- [C2] No rail button is smaller than today: 40 px, avatar 28 px.
- [C3] The bell's place, the message with its 10 s and the 30 s check stay.
