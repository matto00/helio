## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit `0e4d2bcc0a610898628156f59ea0506f529cd769` (since the last review: `e32ad369d..0e4d2bcc0`), live base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### Phase 1: Spec Review — PASS

Issues: none. The five change requests of `evaluation-1.md`:

| # | Request | Result |
| --- | --- | --- |
| 1 | The repeat of the resolved-Connector inference stays inside the read's limit | Fixed. Both single-request reads use `OneRequest`: one clock, started at the first request, and the repeat gets only what is left. The new timing case failed before the fix and passes now |
| 2 | A pending Connector's rotation never reaches the unchecked write | Fixed. Every stored client-credentials Connector is answered or checked before that write. The race spec asserts that the row keeps the completed secret and both addresses |
| 3 | Request classes print `<redacted>` | Fixed for the three classes, with a spec |
| 4 | No API path in the edit form | Fixed. Save is disabled and Enter does nothing while the base URL names another host; the hint names the button to use |
| 5 | The 5-minute default is documented where the design says | Fixed, in the API contract entry and the pending-request schema; `design.md` D2 names both |

The spacing nit, the shared retrier and the look of the fixed fields were also taken up.

### Phase 2: Code Review — PASS

**The `OneRequest` refactor, for every auth type.** A first attempt makes the same call as before: `issuePage` with the same limit, reservations and default time limit. The only addition is one read of its own monotonic
clock, not the retry clock. The time left is consulted only after a refused cached token, which no other auth type can have. The inference of an unsaved Connector also goes through `OneRequest` and issues the same single request.

**The shared retrier.** Building a `RestRetrier` has no side effect and reads no clock, so moving it before the attempt changes nothing for a read that is not repeated. Its only state is the start of the last request,
so a repeat now keeps the source's `minIntervalMs`. The retry count belongs to each attempt, and the read's time limit bounds both.

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build | exit 0 |
| `npm test` | root 1,431 passed; frontend 13,877 passed; 0 failed |
| Backend: all specs of this change, every REST spec, connector, completion, retirement, Google Sheets, read-limit, dry-run and schema-unit specs (115 suites) | 1,059 passed, 0 failed |
| schema drift, OpenSpec hygiene, Scala quality | clean |
| `e2e/hel595-oauth-client-credentials.spec.ts` | 1 passed |

The executor's wider run (2,164 passed, 0 failed) was read, not repeated. `red-run/05` and `06` show the new cases failing before the fixes.

### Phase 3: UI Review — PASS

Edit form and sign-in form checked in the running app at 1440, 1100, 768 and 390 px, in light and dark: no horizontal overflow, no console or page error. Save is disabled for another host and enabled again after the sign-in
settings are changed; the typed address carries over; a path change on the same host then saves. The fixed sign-in fields now
look different from the editable ones in both themes, in the shared disabled style.

### Overall: PASS

### Non-blocking Suggestions

- When the limit of a repeated single request runs out before the request is sent, the text is the paging one ("Pagination total time budget exceeded"), because `issuePage` uses `issueOutcome`'s default
  (`RestRequestIssuer.scala`). The window is a few milliseconds, or a wait for shared read capacity. Naming the request's own limit would be clearer.
- No spec covers `minIntervalMs` across a repeat.
