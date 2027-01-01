## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 000886961ba1c90a8f67a532a3a9f72e94007623, change dir still untracked, nothing implemented. I ran no test
suite. `openspec validate --strict` says valid. Everything else was read in the code.

### What I verified (with evidence)

- **The backend core still holds.** `withSystemContext` runs one transaction (`DbContext.scala`), so `SET LOCAL
  lock_timeout`, the advisory lock, the event and the entry share it. `lockOwner` is the named pattern
  (`DebounceDeliveryOps.scala`). `applyOutcome` is the only production caller of `upsertFiringInternal`, and a failed rule is
  recovered on its own (`AlertEvaluationService.evaluateForOutput`), so a lock timeout cannot fail the run.
- **The claim is atomic.** With the re-checked WHERE, a second concurrent `UPDATE ... announced_at IS NULL` gets no row.
- **`delivered_at`, `since`, `upTo`, hidden tabs, the release window:** the changes made since round 1 agree between design,
  spec and tasks.
- **The phone and rail spec deltas** keep every existing scenario of the requirements they modify (diffed against
  `openspec/specs`). The two alert deltas add requirements that contradict no existing one.
- **The Me menu and the rail** can take the new items as described (`UserMenu.tsx` has `placement="nav"`; `AppRail.tsx` foot
  order is Expand list, Settings, avatar).
- **V181 is free:** the newest migration on `origin/main` is V180.
- **All e2e request recorders.** I went through every recorder that takes all `/api/` paths, and every exact-list assertion on
  the Me menu and tabs. Two are broken by this plan and not named in it (requests 1 and 2).

### Stated selection criterion

No single overall criterion. Per decision, quoted:
- D1: "The inbox is one channel: with HEL-543 a rule can leave it out, so "has an entry" must be a fact of its own."
- D3: "The inbox entry is certain: it is written in the event's own transaction."
- D7: "The run stream cannot carry this alone: it does not exist on Settings, Sources or Connectors, and opening one there is
  a new connection per tab."

### Prior change requests

- skeptic-design-1.md #1: "**The phone spec would contradict itself.** The delta modifies only "Every one of the five current
  routes is escapable via the tab bar". The untouched requirement "Bottom tab bar provides section navigation on phone" ...
  Add a MODIFIED delta for that requirement, with its full text and scenarios, that allows the count in the Me tab's name and
  adds `/alerts` to Me's routes."
  - The accessible name: RESOLVED. `specs/mobile-bottom-nav/spec.md`, first requirement: "to which Me adds the number of
    unread alerts when there are any".
  - Me's routes: RESOLVED. Same requirement: "Me on `/alerts`, `/settings` and `/admin/usage`". All scenarios kept.
- skeptic-design-1.md #2: "**Keeping `since` in `sessionStorage` (D6) breaks an existing browser test, and the plan does not
  say so.** ... Decide in the design, and add a task: either keep `since` somewhere else that still survives a reload, or
  narrow those assertions to what they protect" — RESOLVED. D6 now keeps `since` in memory only and covers a reload with the
  navigation entry's type and 60 s. Nothing is written to `sessionStorage`. Task 2.2 cites D6 and task 3.9 tests the reload.
- skeptic-design-1.md #3: "**A background request every 30 s breaks the browser tests that count every request, and no task
  covers it.**"
  - "Tests that require exactly zero `/api` requests in a window": RESOLVED for the files I listed (D7 and task 3.10, one
    helper, exact path). My round 1 list was incomplete: see request 1.
  - "Tests with a budget of 90 requests in 60 s ... Do not raise the 90 silently": RESOLVED. D7 keeps 90 for everything else
    and adds a check on the sum (110 of 120).
  - "Keeping the decision is fine, but give the reason and include this cost": UNRESOLVED. A reason is given, and it is
    false. See request 3.

### Criterion drift

Unchanged. All three quoted criteria are word for word the same as in round 1.

### Verdict: REFUTE

The design is sound and nothing structural has to change. Three narrow corrections remain. The first two are certain CI
failures that the plan's own list leaves out. CI time is the scarce thing here, and local jest would not show either.

### Change Requests

1. **`e2e/hel1578-home-changed-dot.spec.ts:137-143` will fail every time, and D7's list does not include it.** The test
   records every `/api/` request on `/home`, then requires that nothing falls outside a fixed list of allowed paths
   (`expect(calls.filter((c) => !own.test(c))).toEqual([])`). The monitor reads `GET /api/alert-inbox/status` when the app
   opens, and that is on `/home`. So this is not a random failure, it is a certain one. D7 names exactly "hel1631, hel1632,
   hel1684, hel1733". Add hel1578-home-changed-dot to D7 and to task 3.10, using the same helper.
   I checked the other recorders that take every path (hel1392, hel1575, hel1634, hel1683, hel1734, hel1783, hel2172,
   hel2288). They filter by path afterwards and are not affected.

2. **`e2e/support/hel1583-glass-nav/menus.ts:53-58` will fail every time, and no task covers it.** It asserts the exact rows of
   the phone's Me menu: `toHaveText(["Settings", "Usage", "Getting started", "Sign out"])`. D8 puts "Alerts" first. Add the
   edit to task 2.3: "Alerts" becomes the first entry of that list. The spec delta already says so, so it is a real contract
   change and not a weakened test.

3. **D7's reason for not exempting the status read is wrong.** D7 says: "the exemption hook runs before the sign-in check, so
   an exempt path could be called without any limit by someone who is not signed in." The code does the opposite.
   `RateLimitDirective.rateLimit` resolves the credential first. `case Missing => credentialless` applies the per-address
   budget whether or not the request is exempt, and `exempt` is looked at only for a signed-in caller.
   `ApiRoutesCoreWiring.scala:163` wires that budget, and `ClientIpRateLimiterSpec:142` tests it ("count an exempt request
   that carries no credential"). The decision can stay. Replace the reason with a true one, for example: an exempt path has no
   limit at all for a signed-in caller unless it gets a limiter of its own, and 2 to 6 of 120 requests do not justify one.
   The driver asked for this trade-off, so what he reads must be right.

### Non-blocking notes

Suggestions. None needs another round.

- **An expired session.** D7 covers a failed read and a 429, not a 401. Through `httpClient`, a 401 dispatches `clearAuth` and
  goes to `/login` (`httpClient.ts:29-58`). So a visible, idle tab on any page is now signed out by itself within 30 s of the
  session ending. Today that happens by itself on the dashboard view only. It is probably right, but state it in D7, and test
  it.
- **An unexpected body.** `auth-cookie-migration.spec.ts:150` answers every other `/api` call with `200 {}`. Treat a status
  without a numeric `unread` as a failed read, so the count never becomes "undefined" or "NaN".
- **Lock order between `announce` and `read-all`.** Both update several rows of one owner. Two different query plans can lock
  them in a different order and deadlock, which is a rare 500. Picking the rows first with `ORDER BY alert_event_id FOR UPDATE`
  prevents it. `announce` must then repeat its conditions after the lock.
- **A reloaded sign-in page.** D6 gives the first read of a reloaded document the extra 60 s, and a new sign-in none. When the
  sign-in page itself was reloaded, both rules apply. Say that a sign-in wins.
- **A lock timeout delays the alert.** After a timeout the alert comes with the next breaching run, which can be a day later
  for a daily pipeline. D3 says what happens but the risk list does not. Add one line there.
- **The first message after a reload** waits for the second read, up to 30 s, because the first read has no `since`. An
  immediate second read after a reload would show it at once.
- **Empty heading.** `tasks.md` ends with "## Standing Constraints" and nothing below it.
