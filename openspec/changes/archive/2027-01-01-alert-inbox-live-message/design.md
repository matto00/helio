## Context

`AlertEvaluationService.applyOutcome` stores events through `AlertEventRepository.upsertFiringInternal`, in a
transaction of its own. It runs inside `RunSucceededWritesChain.gatedWrites`, which the run AWAITS before it publishes
`succeeded`, so anything awaited there delays the run. `upsertFiringInternal` returns only the event; a caller cannot
tell a new firing from a re-fire. The page's run stream (`runEventStream.ts`) is open only while a page watches a
pipeline.

## Goals / Non-Goals

**Goals:** the ticket's `Done when`. A seam that email (HEL-532), push (HEL-526) and channels per rule (HEL-543) fit.
**Non-Goals:** building those; a delivery log (HEL-550); purging old alert events.

## Decisions

**D1. Read state in its own table, not on `alert_events`.** The inbox is one channel: with HEL-543 a rule can leave it
out, so "has an entry" must be a fact of its own. `alert_events` changes only through `AlertEventStateMachine`; a
separate table makes it impossible for reading or dismissing to touch the firing state.
`alert_inbox_entries(alert_event_id TEXT PK -> alert_events ON DELETE CASCADE, owner_id UUID -> users ON DELETE CASCADE, delivered_at, read_at, dismissed_at, announced_at)`.
ENABLE + FORCE RLS, owner policy with USING and WITH CHECK, explicit grant to `helio_privileged` (V177's form).
Partial indexes: unread `(owner_id, delivered_at, announced_at) WHERE read_at IS NULL AND dismissed_at IS NULL`, and
list `(owner_id, delivered_at DESC, alert_event_id DESC) WHERE dismissed_at IS NULL`. **Events from before V181 get no
entry**: they are not in the inbox, neither read nor unread, so no owner meets a flood after the release. The same
holds for an event the previous version stores while V181 is being rolled out. One that is still active stays out
while it keeps re-firing and enters when it fires anew (after a resolve, or when a snooze ends). Additive, so the
previous version runs beside it.

**D2. "Newly fired" is decided where the event is written.** `upsertFiringInternal` returns
`FiringOutcome(event, newlyFired)`: true for an insert and for `snoozed -> firing` (an expired snooze), false for
every other re-fire. It first takes `pg_advisory_xact_lock(hashtext('alert-rule:' || id))` as its own statement (the
`DebounceDeliveryOps.lockOwner` pattern), and `resolveInternal` takes the same lock. Without it two instances
evaluating one rule can both find no active event and insert two.

**D3. The inbox entry is certain: it is written in the event's own transaction.** When `newlyFired`, the upsert runs,
before it commits, `AlertInboxEntries.recordAction(event)`:
`INSERT (alert_event_id, owner_id, delivered_at) ... ON CONFLICT (alert_event_id) DO UPDATE SET delivered_at = ..., read_at = NULL, dismissed_at = NULL, announced_at = NULL`
(the conflict is an ended snooze). `delivered_at` is `clock_timestamp()`, taken after the lock wait, so times follow
the order entries appear. Event and entry exist together or not at all; there is no moment where the process can stop
and lose the alert. If the insert fails, the transaction rolls back, `evaluateForOutput`'s per-rule `recover` logs it,
the run is untouched, and the next breaching evaluation finds no active event and fires anew. This is not the run's
transaction, and adds one single-row insert to a write the run already waits for. So that waiting for a lock cannot
hold the run, the transaction starts with `SET LOCAL lock_timeout = '3s'`; a timeout is the same logged failure.
HEL-543 makes this step conditional on the rule.

**D4. Channels outside the database go through a dispatcher nobody waits for.** In `services/alerts/delivery/`:

- `AlertNotification(event, rule, firedAt)`: everything a channel needs; `firedAt` is `firstFiredAt` for a new event
  and `lastEvaluatedAt` for a snooze that ended. `(event.id, firedAt)` identifies one firing.
- `trait AlertDeliveryChannel { def name: String; def deliver(n: AlertNotification): Future[Unit] }`.
- `AlertDeliveryDispatcher(channels)`, `def newlyFired(n): Unit`: starts each channel detached (`Future.delegate`),
  isolated from the others, up to 3 attempts (waits 1 s, 5 s by the Pekko scheduler, injectable for tests), then one
  ERROR log line with channel, event and rule ids. It never throws and returns nothing to wait for. The engine calls
  `newlyFired` once, after the commit, only for a new firing. The wiring registers no channel yet: HEL-532 and HEL-526
  each add one to that list and the engine does not change. Tests drive it with fake channels.

**D5. API, all owner-scoped through `withUserContext`** (and an explicit `owner_id` filter). Top-level prefix
`alert-inbox`, because `/api/alerts/:id` would take `inbox` as an id.

| Route                                           | Answer                                                                                                    |
| ----------------------------------------------- | --------------------------------------------------------------------------------------------------------- |
| `GET /status?since=`                            | `{unread, unannounced, asOf}`; `unannounced` is 0 without `since`; `asOf` is the database's now minus 5 s |
| `GET /?before=`                                 | `{items, nextCursor?}`, newest delivered first, 50 a page, keyset cursor (delivered time and id)          |
| `POST /announce {since}`                        | `{count, severity?, ruleName?}` (highest severity; name only for one); claims, see D6                     |
| `POST /read-all {upTo}`                         | status; marks entries delivered up to `upTo` (the newest the user saw)                                    |
| `POST /:eventId/read`, `POST /:eventId/dismiss` | status; idempotent; 404 for an unknown or another user's id                                               |

An item: `{eventId, ruleName, severity, state, value, firedAt, deliveredAt, read, output?: {id, name, pipelineId}}`.
Names come from a join under the user's own context; the Output is a LEFT JOIN, absent when the user can no longer
read it. `state` is the event's current state (an expired snooze reads `firing`, as `findAll` does). Dismiss also sets
`read_at`. Bad input is 400. `status` is one query on the unread index. Routes are mounted by one `AlertRouteGroup`
that also takes over the two existing alert lines, so `ApiRoutesTree.scala` (399 lines) does not grow.

**D6. "Once" is a claim in the database.** `announce` is one
`UPDATE ... SET announced_at = now() WHERE owner AND read_at IS NULL AND dismissed_at IS NULL AND announced_at IS NULL AND delivered_at >= :since RETURNING`,
over rows locked in `alert_event_id` order (as is `read-all`, so the two cannot deadlock). Two tabs, or two instances,
racing: the second waits for the row, re-checks the WHERE and gets nothing. So one alert is shown by ONE tab of ONE
device: with a phone and a desktop open, only one shows the message, and both show the count and the entry (accepted).
A claim whose answer is lost is not repeated (at most once; the count stays). `since` is the `asOf` of the document's
first status read (a tab opened in the background makes it when it is first shown), kept in memory only
(`auth-cookie-migration.spec.ts` rightly demands an empty `sessionStorage`). When the document was opened by a reload
(the navigation timing entry's type is `reload`) the first read of that document takes `asOf` minus 60 s, so an alert
delivered around the reload is still shown; the claim keeps one already shown from coming back, and a second status
read with that `since` follows at once. A sign-in on a reloaded sign-in page counts as a sign-in, not as a reload. Any
other opening, and a new sign-in, starts at `asOf`, so old alerts are not announced. The 5 s in `asOf` covers an entry
whose transaction was open at that moment. A tab hidden for hours shows one grouped message when it is shown again.
`upTo` and the list cursor go back as the exact strings received (microseconds).

**D7. Live signal: a light poll, hurried by the stream that is already open.** The run stream cannot carry this alone:
it does not exist on Settings, Sources or Connectors, and opening one there is a new connection per tab. Instead a
visible tab reads `status` every 30 s (2 of its 120 requests a minute), on becoming visible (at most once per 15 s),
and about 1 s after any already open run stream reports a run's end (`services/runFinished.ts`, a small emitter fed by
`pipelineRunFanout`'s `runStatus` and `usePipelineRunEvents`' terminal event), at most one such extra read per 15 s (a
later one waits, it is not dropped). Hidden tabs read nothing. One read in flight at a time. Only when
`unannounced > 0` is `announce` called. The database is the shared truth, so several instances need nothing more. No
exemption from the general limiter: it is 2 of 120 requests a minute, at most about 10 in a busy one (4 more after
runs, 4 more on becoming visible), and exempt it would have no limit at all for a signed-in caller unless it got a
limiter of its own, which is not worth it for that saving. A failed or 429 read, or an answer without a numeric
`unread`, keeps the last count and waits for the next tick. A 401 ends the session as any other request's 401 does, so
an idle visible tab learns it is signed out. **Browser tests that count requests.** A background read would make them
fail at random. One shared helper, `e2e/support/backgroundReads.ts`, recognises exactly `GET /api/alert-inbox/status`.
The "no request" recorders (hel1631, hel1632, hel1684, hel1733) and the list of allowed paths on Home
(`hel1578-home-changed-dot.spec.ts:137`) leave it out. `ApiRequestCounter` counts it on its own line: the target of 90
stays as it is for everything else, and a second check holds the sum, background reads included, to at most 110 of the
limit of 120.

**D8. Frontend.** `features/alerts/{types,services,state,hooks,ui}`. `alertInboxSlice` holds unread, items, cursor and
load state, and resets on `clearAuth`. `useAlertInboxMonitor` is called from `useAppShellLifecycle` (`App.tsx` is at
395 lines). Module-level state registers with `sessionReset`.

- **Rail:** a `Bell` link at the foot, directly above Settings (after "Expand list"), `aria-label` "Alerts" or
  "Alerts, 3 unread", with an `UnreadCount` pill: `--app-text` ground, `--app-bg` text (neutral, the §9 changed-dot
  rule; never the accent), at most "99+".
- **Phone:** the pill on the Me tab's icon ("Me, 3 unread alerts"), and a first menu row "Alerts" (phone placement
  only; the desktop has the bell). `/alerts` joins the Me tab's `activePrefixes`. No sixth tab.
- **Page `/alerts`:** a registry entry with `showInNav: false`, `pickerId: "other"`. A visible title "Alerts"
  (`PageHeader`). A `<ul>`; each row has the
  severity as icon and word, the rule name (a link to the Output when readable, which also marks it read), "Value 42"
  or "Value 120, compared with 100", the state word ("Still firing", "Resolved", "Acknowledged", "Snoozed"), the
  relative time since `deliveredAt` (the sort key), and "Mark as read" and "Dismiss". Unread is a dot, weight and a
  spoken "Unread". "Mark all as read" above the list when something is unread; "Show older" below when there is a
  cursor. After Dismiss the focus goes to the next row's Dismiss, the previous one's, or the page's region. "Mark as
  read" sends the focus to the row itself, so a second Enter does not dismiss. When "Mark all as read" removes its
  button the focus goes to the page's region, and when "Show older" loads the last page it goes to the first new row's
  Dismiss. Skeleton
  while loading, `EmptyState` "No alerts" / "When an alert fires, it appears here." (no link: there is no rule
  builder), `InlineError` "Failed to load alerts." with the retry pattern other pages use. A failed action shows an
  error toast and restores the row. The page re-reads its first page when the count changes from outside, and after a
  claim that returned an alert (the count can then be unchanged), and merges it by event id, so older pages already
  shown and the focus stay.
- **Message:** one toast per claim: "Alert: <name>" for one, "3 new alerts" for more, action "View" to `/alerts`.
  Severity info, warning and critical map to the info, warning and error variants.
- **Route registration:** `/alerts` also joins `CspRoutePatterns.scala` and its shared fixture.

## Risks / Trade-offs

- [A rule alternating between breach and clear creates an entry each time] -> messages are grouped per read and the
  shown count is capped; coalescing belongs to HEL-2343. [A lock timeout delays an alert to the rule's next breaching
  run] -> logged; 3 s is far above a normal wait. [Up to 30 s delay without a run stream] -> accepted; about 1 s with
  one.
- [HEL-562 edits the same wiring files] -> edits stay small; whoever merges second merges main first.

## Migration Plan

V181 (re-check `origin/main` before the merge; HEL-562 holds V182). Rollback: drop the table.

## Planner Notes

Self-approved: own table, polling with a nudge, a page rather than a popover, the phone place (pattern: Usage in the
Me menu), texts. No new dependency and no new environment variable.
