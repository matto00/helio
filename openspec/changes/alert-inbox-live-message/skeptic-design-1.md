## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 000886961ba1c90a8f67a532a3a9f72e94007623, with the change dir still untracked. Nothing was run except
`openspec validate --strict` (valid). Everything else below was read in the code.

### What I verified (with evidence)

- **The backend core holds.**
  - `upsertFiringInternal` returns only the event, and no unique constraint or lock protects "one active event per rule"
    (`AlertEventRepository.scala`, V61). The D2 race is real. Taking the lock as its own statement matches
    `DebounceDeliveryOps.lockOwner`.
  - `gatedWrites` runs `alertEvaluation()` and is awaited before `succeeded` is published (`RunSucceededWritesChain.scala`).
    So an extra read after a run ends will find the entry, and anything awaited does delay the run, as the design says.
  - `evaluateForOutput` recovers each rule on its own, so a failed entry insert cannot fail the run.
- **The entry is certain** (driver decision): D3 writes event and entry in one transaction. The ended-snooze conflict path,
  the re-fire path and "no entry before V181" are consistent between design, spec and tasks.
- **Isolation.** The policy form matches V177. Rules can only target an Output the caller owns (`OutputRepository.findByIdOwned`).
  `outputs_select` goes through `helio_can_access_pipeline`, so the LEFT JOIN in D5 behaves as described.
- **File sizes and places.** `App.tsx` 395 and `ApiRoutesTree.scala` 399 lines are right. The rail foot is Expand list,
  Settings, avatar (`AppRail.tsx`). The neutral colour rule exists (DESIGN.md §9, changed dot). The Usage row in the Me menu
  is a fair precedent for the phone place.
- **Every ticket criterion has a decision and a task.** No placeholders found.
- **Three places where the plan meets existing rules or tests and does not deal with it:** see the change requests.

### Stated selection criterion

No single overall criterion. Per decision, quoted:
- D1: "The inbox is one channel: with HEL-543 a rule can leave it out, so "has an entry" must be a fact of its own."
- D3: "The inbox entry is certain: it is written in the event's own transaction."
- D7: "The run stream cannot carry this alone: it does not exist on Settings, Sources or Connectors, and opening one there is
  a new connection per tab."

### Verdict: REFUTE

The architecture is sound and needs no rework. The three requests are narrow.

### Change Requests

1. **The phone spec would contradict itself.** The delta modifies only "Every one of the five current routes is escapable via
   the tab bar". The untouched requirement "Bottom tab bar provides section navigation on phone"
   (`openspec/specs/mobile-bottom-nav/spec.md:10-26`) still says:
   - "Each tab SHALL carry an accessible name equal to its label". The plan names the tab "Me, 3 unread alerts".
   - "Me on `/settings` and `/admin/usage`. No tab is current on routes that belong to none of them". The plan makes Me
     current on `/alerts`.

   Add a MODIFIED delta for that requirement, with its full text and scenarios, that allows the count in the Me tab's name and
   adds `/alerts` to Me's routes.

2. **Keeping `since` in `sessionStorage` (D6) breaks an existing browser test, and the plan does not say so.**
   `e2e/auth-cookie-migration.spec.ts` asserts that `sessionStorage` has no key at all right after landing on `/home`
   (`toHaveLength(0)` at lines 77 and 115, also 162 and 324). The monitor writes its key after its first status read, which
   happens on that page. The result is a failure, or a flake that depends on timing. Decide in the design, and add a task:
   either keep `since` somewhere else that still survives a reload, or narrow those assertions to what they protect (no
   session token under any key or value; the binding rule is `frontend-auth-state/spec.md:153`). If the test is narrowed, it
   must still fail when a token is stored under an unexpected key.

3. **A background request every 30 s breaks the browser tests that count every request, and no task covers it.**
   - Tests that require exactly zero `/api` requests in a window, counted by a recorder that takes every `/api/` path:
     `hel1631-draft-mode-burst-discard-save.spec.ts:70, 131, 239`, `hel1631-draft-mode-server-step-and-navigation.spec.ts:94`,
     `hel1632-live-output-baseline-burst-and-stale.spec.ts:75`, `hel1632-live-output-server-step-and-screenshots.spec.ts:62`,
     `hel1733-draft-outputs-shapes-drafts-live-output-and-discard.spec.ts:109`,
     `support/hel1733-draft-outputs-shapes/mode.ts:94`, `support/hel1684-draft-structural/mode.ts:115`.
     A poll tick, or the read after a run ended, inside the window fails them at random.
   - Tests with a budget of 90 requests in 60 s (`support/apiRequestCounter.ts:12`), among them the modal scroll test that the
     driver's notes already record at 91 to 92. Each full page load now adds one request, and each visible minute two more.

   These would be new random failures on main, caused by this change, and local unit tests would not show them. State the
   handling in the design and add a task. For example, leave `GET /api/alert-inbox/status` out of the "no request" recorders
   by its exact path in one shared place, and never the other `/api/alert-inbox` routes. For the budget tests, say how the
   extra requests fit. Do not raise the 90 silently. D7 says "No exemption from the general limiter", while the driver asked
   to keep the count out of the budget "where you can" and an exemption hook already exists (`ApiRoutesTree.scala:133`, used
   by the draft preview, which has its own limiter). Keeping the decision is fine, but give the reason and include this cost.

### Non-blocking notes

Suggestions. None needs another round.

- **Route list to register.** A new page route must be added to `CspRoutePatterns.scala` and
  `shared-test-fixtures/csp-reports/route-patterns.json`. `CspRoutePatternsSpec` and `routePatterns.test.ts` fail without it.
  Name it in task 2.3.
- **`delivered_at` is the transaction's start, not the delivery.** `DEFAULT now()` and `SET delivered_at = now()` are fixed
  before the lock wait. Two small gaps follow:
  - "Mark all as read" can mark an alert nobody saw. Alert A waits for its lock, B is delivered and shown, A commits with an
    earlier time than B, and `upTo` = B marks A read.
  - `lock_timeout` applies to each lock, not to the transaction, so two waits can pass the 5 s margin in `asOf`.

  Writing `clock_timestamp()` explicitly in the insert and the conflict branch, after the lock, closes nearly all of both.
- **Time format.** Postgres keeps microseconds and a JavaScript `Date` keeps milliseconds. Say that `since`, `upTo` and the
  cursor are passed back as the exact string received. Otherwise "read-all" can miss the newest row.
- **Long-hidden or restored tabs.** Browsers restore `sessionStorage` when a closed tab or window is reopened, and a tab can be
  hidden for days. The next read then announces everything since the old `since` as "14 new alerts". The spec text allows it,
  but it is close to "do not show old alerts as new". Consider a maximum age for `since`, or put it on the morning list.
- **Deploy window.** While the previous version still runs beside V181, an alert it stores gets no entry and stays out as long
  as it keeps re-firing. The design and spec speak only of events "before V181" or "before this table existed". Add the case.
- **Which time a row shows.** The list sorts by `deliveredAt`, an item also has `firedAt`, and D8 says only "the relative time".
  After an ended snooze the two differ and the list would look out of order. Name `deliveredAt`.
- **Test gaps.** The bounded lock wait has a spec sentence but no scenario or task (3.1 to 3.3): a held lock must end as a logged
  failure with the run unaffected. Also test that "Output absent" holds for a non-superuser role, because the development
  database user skips row security.
- **Becoming visible.** D7 limits only the run-end reads. Quick tab switching sends one read each time.
  `tabsBrowserTriggers.ts` already limits the same trigger; follow it.
- **Older pages.** D8 re-reads the first page when the count changes from outside. Say what happens to rows loaded with "Show
  older" and to the focus.
- **Wiring size.** The evaluation service is built in `ApiRoutesPipelineWiring.scala`, which is at 393 lines. Passing the
  dispatcher in leaves little room under 400.
- **Checked and fine.** Sign-in sessions have no sliding expiry that I could find, so the poll does not keep a session alive.
  The toast default of 4 s and the error variant's assertive announcement match the toast spec.
