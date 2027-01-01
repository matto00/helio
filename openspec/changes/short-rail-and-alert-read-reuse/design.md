## Context

**Missing label, proven** (`.concertino/scratch/HEL-2348/probe1/requests.txt`, a trace of the unchanged test). One user
opens 8 pipeline pages inside one fixed 60 s window. The limiter charges by user (`InMemoryRateLimiter`, 120 per 60 s).
The 120th charged request is answered at +29.6 s, in the light `live-prefix` page; the next 11 get 429, among them
`/pipelines/:id` and `/steps`, so the page shows "Rate limit exceeded" and no source card. Of the 120, 16 are
`GET /api/alert-inbox/status`. Without them the whole test needs 114. The `/sample` route itself is not limited here
(the test answers it). CI shows the same test failing at the same case.

| One full page open        | dev (StrictMode) | production |
| ------------------------- | ---------------- | ---------- |
| inbox reads, opened       | 2                | 1          |
| inbox reads, reloaded     | 3                | 2          |
| inbox reads, in-app moves | 0                | 0          |

So one read per open is still too many for this test: 114 + 9 = 123. A real user meets it only by opening full pages
quickly (about 8 pipeline pages in a minute); moving inside the app costs no inbox read.

**Rail, measured at 1280 px wide, dark = light.** Logo, 6 nav items, Alerts and Settings are 40 px, the avatar 28 px:
388 px, 428 px with "Expand list". Gaps add 72 px (80 px), so the rail needs 460 px (508 px). Below that the logo, a
shrinkable flex item, is squashed from 40 to 20 px, and then the page overflows: `scrollHeight` at 400 is 428 (476).

## Goals / Non-Goals

**Goals:** the ticket's `Done when`, with the three tests unchanged. **Non-Goals:** see the proposal.

## Decisions

**D1. One compact step by height query, in `AppRail.css`.** Under `@media (max-height: 460px)`, and under
`@media (max-height: 508px)` when "Expand list" is shown (a modifier class `app-rail--with-expand` set by `AppRail.tsx`
from the same condition that renders the button): rail padding `var(--space-1) 0`, logo `margin-bottom: var(--space-1)`,
nav and foot `gap: 0`. Sum with the list open: 388 + 12 = 400. `.app-rail__logo` gets `flex-shrink: 0` at every height:
it changes nothing where the rail fits, and keeps the logo at 40 px where it does not. Every button keeps its 40 px
(28 px avatar) and its inset focus ring (`outline-offset: -2px`), which touching neighbours do not cover. Height queries
have a precedent (`PipelineMobile.sideways.css`); DESIGN.md §4 fixes widths only. The literal is at most the height at
which the normal rail just fits, so a fractional height (browser zoom) never falls between the two states.
Not taken: a fluid `calc()` from `100dvh` (sub-pixel positions, arithmetic in place of tokens); `:has()` for the button
(the class is explicit and testable); scrolling inside the rail (the owner chose spacing).

**D2. With the list collapsed, a window of 440 px or less hides the logo.** Its buttons alone are 428 px, so no spacing
can fit 400, and the ticket forbids smaller buttons. Owner's answer (2027-01-01): "Hide the logo there", only in that
state; the logo opens Home, as the Home button right below it does. `@media (max-height: 440px)`:
`.app-rail--with-expand .app-rail__logo:not(:focus) { display: none }`, which also takes it out of the tab
order. The sum is 396 px. While the logo holds the focus it stays, so a resize never drops the focus; it goes
when the focus moves on. When it goes the items move up, and `useIndicatorSlide` measures the active
wash only after a commit of its component or a resize of the rail. So `AppRail.tsx` commits once on the logo's `onBlur`
(a counter in `useReducer`), which places the wash on the active item again; the shared hook is not changed. The limit is 440 and not 439 for the same reason as in D1 (fractional heights).

**D3. A page open reuses an inbox check that is less than 30 s old.** New module
`features/alerts/state/lastAlertStatus.ts`: one `localStorage` entry `helio.lastAlertStatus` with
`{userId, unread, asOf, readAt}` (`readAt` is this browser's clock). Reading it validates every field and returns
nothing for another user, an age below 0 or of 30 s and more, or unreadable storage; storage errors never surface.
In `useAlertInboxMonitor`, each time the effect starts:

- **When is the first read?** If the tab is visible, the document was not loaded on `/alerts`, and there is a usable
  entry: at `readAt + 30 s`, then every 30 s, and the entry's `unread` is reported now. Otherwise at once, as today.
  This does NOT depend on `documentSince`, so a second start in the same document (StrictMode, or a remount of the
  shell) finds the same entry and keeps the same wait.
- **Since when?** Only when the wait above applies and `documentSince` is null is it set from the entry's `asOf`, by the SAME function as a first
  read: minus 60 s if the document was opened by a reload, which `reloadAllowed` permits once per document. A second
  start leaves it alone.

The entry is written after every successful status read, for the user the read was made for (after the existing session
epoch check). The three own actions (mark read, dismiss, mark all) put the `unread` of their successful answer into an
existing entry, which keeps its `readAt`, under the same epoch check, in the thunks' async bodies (`alertInboxSlice.ts`), never in a reducer; nothing watches the store's value, whose initial
0 and reset to 0 are not answers. So a reload right after a dismissal does not show the old number. A document loaded
on `/alerts` reads at once, so its fresh list and the count agree. An in-app move to `/alerts` sends no status read,
as today: the count follows the 30 s check. A tab that is opened hidden stays as it is today: it makes its first read when shown, so it never announces what fired before.

**D4. StrictMode costs no second read.** The first read starts from the timer that also handles the wait in D3 (0 ms
when there is nothing to wait for) and is cancelled by the effect's cleanup. Development then sends what production
does. Expected reads in the failing test: 1 on Home, then one per 30 s: at most 3, so at most 117 of 120.

**D5. What a user can notice.** The count on a just-opened page is up to 30 s old, as on any open page today. An alert
delivered around a reload is announced with the next check (up to 30 s) instead of at once; none is lost, because
`since` reaches back. An alert delivered between two page opens less than 30 s apart is now announced; before, a page
opened by a link never announced it. Claims stay in the database, so one alert still shows once on one device.

**D6. `localStorage`, not `sessionStorage`.** `e2e/auth-cookie-migration.spec.ts` demands an empty `sessionStorage`
after sign-in and stays unchanged. The precedent for user data that sign-out removes is `helio.recentVisits`. The key
joins `STORAGE_KEYS_CLEARED_BY_HOOK` with a registered session-reset hook, so `sessionResetGuard.test.ts` covers it. It
holds a number and two times, no alert content. Tabs share it, so a link opened in a new tab saves its read too.

## Tests

- Jest, `useAlertInboxMonitor.test.tsx` (new cases; red first against today's code): a second document within 30 s
  sends no read, shows the kept count, and reads at the 30 s mark with the right `since`; an entry of another user, a
  stale one and a broken one are ignored; a document loaded on `/alerts` and a hidden tab read as today; an own action
  updates the kept count. Under StrictMode: without an entry one read; with a usable entry no read before the 30 s
  mark, for a normal open and for a reload, whose look back is applied exactly once. The expectations of existing cases
  stay; the `mount()` helper gains the `auth` slice and `localStorage` is cleared between cases.
- Browser: the two failing spec files, unchanged, prove the release blocker. One new case in the existing
  `e2e/hel1574-shell-rail-rail-and-list.spec.ts` (only a browser lays out the rail): one theme, heights 400 and 461 with
  the list open; 400, 441, 461 and 509 with it collapsed: no page scroll, every item inside the window at its size,
  normal spacing above the limits, no logo at 400 (and not reached by Tab), the logo at 441; and a focused logo keeps
  the focus when the window becomes short, and after one Tab it is gone, nothing scrolls and the wash lies on the
  active item. Mutations: without the D2 rule, and without the commit on blur, a step is red. About 6 s.

- Nightly run: `gh workflow run e2e-slow.yml --ref <branch>`, started by the orchestrator after main is merged, the final
  gate has passed and the branch is pushed (in the CI slot the driver gives). It must be green before the auditor is
  spawned; a red job is judged like any CI failure. The run's link and result go into the PR body.

## Risks / Trade-offs

- [The failing test has only about 3 requests to spare, as it had 6 before HEL-517] -> named in the PR; the test must
  stay unchanged, and trimming the page's other 12 requests is a change of its own.
- [Touching 40 px buttons on a landscape phone above 768 px wide (915x412) have a pitch of 40, not 44] -> without this
  the avatar is off screen there; the buttons themselves do not shrink.
- [Two browsers' clocks or a changed clock] -> an age below 0 is ignored; the worst case is one read too many or a wait
  of at most 30 s.

## Planner Notes

Self-approved: the step values, the key name, reuse across tabs. No dependency, no migration. Main is merged before the
final gate; HEL-562 edits the auth files, not these.
