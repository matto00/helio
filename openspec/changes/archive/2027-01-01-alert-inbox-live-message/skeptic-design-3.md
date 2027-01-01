## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 000886961ba1c90a8f67a532a3a9f72e94007623, change dir untracked, nothing implemented. I ran no test suite.
`openspec validate --strict` says valid. Everything else was read in the code.

### What I verified (with evidence)

- **Certain entry (D2, D3).** `upsertFiringInternal` and `resolveInternal` each run as one `withSystemContext` transaction
  (`DbContext.scala`, `AlertEventRepository.scala`), so the lock, the event and the entry commit together. A failed rule is
  recovered alone in `evaluateForOutput`, so a lock timeout cannot fail the run. `gatedWrites` is awaited before `succeeded`
  is published, so a read after the run's end finds the entry.
- **Once (D6).** I walked through: an entry open during the first read, a reload, a sign-in on a reloaded page, two tabs, an
  ended snooze. `asOf` minus 5 s covers the gap between `clock_timestamp()` and the commit. Rows locked in order with the
  conditions checked again give a second caller nothing and remove the deadlock between `announce` and `read-all`.
- **Limiter reason (D7).** It now matches `RateLimitDirective.rateLimit`: `exempt` is read only for a resolved credential.
- **401 (D7).** It matches `httpClient.ts`: any 401 outside the listed auth paths clears the session.
- **Browser recorders.** I went through the recorders that take every `/api/` path again. Those outside D7's list filter by
  path afterwards (hel1392, hel1575, hel1683, hel1734, hel1780 to hel1786). D7's list is complete for requests.
- **Phone and rail.** `UserMenu.tsx` with `placement="nav"`, the `AppRail.tsx` foot and `navDestinations.ts` can take the
  planned items. The names "Me" and "Alerts" stay plain when nothing is unread, so exact-name tests keep passing.
- **Migration.** The newest on `origin/main` is V180. V181 is free.
- **Acceptance criteria.** Each one has a decision, a scenario and a task. No placeholders.

### Stated selection criterion

No single overall criterion. Per decision, quoted:
- D1: "The inbox is one channel: with HEL-543 a rule can leave it out, so "has an entry" must be a fact of its own."
- D3: "The inbox entry is certain: it is written in the event's own transaction."
- D7: "The run stream cannot carry this alone: it does not exist on Settings, Sources or Connectors, and opening one there is
  a new connection per tab."

### Prior change requests

- skeptic-design-1.md #1: "**The phone spec would contradict itself.** ... Add a MODIFIED delta for that requirement, with its
  full text and scenarios, that allows the count in the Me tab's name and adds `/alerts` to Me's routes."
  - The accessible name: RESOLVED (`specs/mobile-bottom-nav/spec.md`: "to which Me adds the number of unread alerts when
    there are any").
  - Me's routes: RESOLVED (same requirement: "Me on `/alerts`, `/settings` and `/admin/usage`").
- skeptic-design-1.md #2: "**Keeping `since` in `sessionStorage` (D6) breaks an existing browser test, and the plan does not
  say so.**" — RESOLVED. D6: "kept in memory only"; the reload is covered by the navigation entry's type.
- skeptic-design-1.md #3: "**A background request every 30 s breaks the browser tests that count every request, and no task
  covers it.**"
  - "Tests that require exactly zero `/api` requests in a window": RESOLVED (D7 and task 3.10, one helper, exact path).
  - "Tests with a budget of 90 requests in 60 s ... Do not raise the 90 silently": RESOLVED (90 stays; the sum is held to 110).
  - "Keeping the decision is fine, but give the reason and include this cost": RESOLVED. The reason is now true, see above.
- skeptic-design-2.md #1: "**`e2e/hel1578-home-changed-dot.spec.ts:137-143` will fail every time, and D7's list does not
  include it.**" — RESOLVED. D7 names `hel1578-home-changed-dot.spec.ts:137`; task 3.10 names "hel1578's path list".
- skeptic-design-2.md #2: "**`e2e/support/hel1583-glass-nav/menus.ts:53-58` will fail every time, and no task covers it.**" —
  RESOLVED. Task 2.3 names "the Me menu rows in `e2e/support/hel1583-glass-nav/menus.ts`".
- skeptic-design-2.md #3: "**D7's reason for not exempting the status read is wrong.** ... Replace the reason with a true one"
  — RESOLVED. D7: "exempt it would have no limit at all for a signed-in caller unless it got a limiter of its own".

### Criterion drift

Unchanged. The three quoted criteria are word for word those of rounds 1 and 2.

### Verdict: CONFIRM

The design is sound and can be built as written. No open point changes a decision.

### Non-blocking notes

The first one must be done, or CI fails. It is one list entry that an existing guard demands by name, not a design choice, so
it needs no new round. Add it to task 2.3 before the executor starts.

1. **Add `/alerts` to the route tour.** `e2e/hel1585-document-never-scrolls-guard-preconditions.spec.ts:30-38` reads the routes
   from `AppRoutes.tsx` and fails on one missing from `ROUTES` in `e2e/support/hel1585-document-never-scrolls.ts`. Entry:
   pattern and path `/alerts`, label "alerts", heading "Alerts". Local jest does not show this. `sections.test.ts` and
   `navDestinations.test.ts` hold exact lists too; local jest shows those.
2. **The table in D5 lost its line breaks** when the file was rewrapped ("| Route | Answer | | --- | --- | |"). Every route is
   still there, but restore the table so that nobody misreads it.
3. **"2 to 6 of 120 requests" in D7 is a little low.** 2 polls, up to 4 reads on becoming visible and up to 4 after runs make 10 in
   the worst minute, plus claims. The decision stands. Correct the figure, because the driver reads it.
4. **The 110 check needs one place to live.** About ten files compare `maxWindow` with `MAX_WINDOW_TARGET` by hand. Put the sum
   into the report and one shared assertion, or the second check will be missing in most of them.
