## Standing Constraints

- [C1] Red first: the red run is recorded whole by the runner and committed before any production code changes.
- [C2] The egress guard, its order, its messages and the pinning are unchanged; P3 specs are not edited.
- [C3] Capacity (permit, slot, body or parse reservation) is released when the read has ended, never on a timer alone.
- [C4] An aborted lane opens no further connection, and a lane is given back only after a body read to its end.
- [C5] A deadline throws the lane's switch with `abort(exception)`, never `shutdown`, so a cut body can never read as complete.

### Backend

- [x] 1.1 Commit the red specs and `red-run/*.txt` (design P1) on unchanged production code
- [x] 1.2 Move the kill-switch transport wrapper out of `GuardedObjectFetch` to a shared place (D2)
- [x] 1.3 Turn `PinnedPoolSettingsCache` into the lane registry (D1), pinned settings values unchanged
- [x] 1.4 Add `PinnedExchange` (D3): aborted mark refused at materialization, `answer` and `ended`, the 5 s mark
- [x] 1.5 Run the host lookup for REST and `fetchUrl` on the blocking-IO dispatcher inside the deadline (D7)
- [x] 1.6 Send `RestRequestIssuer` reads through it; separate request time from capacity waits (D4, D5)
- [x] 1.7 Send the connection test through it, 15 s and message unchanged (D4)
- [x] 1.8 Send `fetchUrl` through it at 60 s (D4)
- [x] 1.9 Give the unpaged run read its total limit across HEL-597 retries (D4)
- [x] 1.10 Abort the paged request at the budget; release permit, slot and body only when the read has ended (D6)
- [x] 1.11 Update `domain/connectors/README.md` and the scaladoc the change makes wrong

### Tests

- [x] 2.1 The red specs of 1.1 are green, output saved
- [x] 2.2 Lane specs: exclusivity, reuse, abort isolation, 60 parallel requests, blackholed connect, no accept after abort
- [x] 2.3 Repeated immediate POSTs after a cancelled 429, error and over-limit body all succeed
- [x] 2.4 Slow-lookup spec: answered at the deadline, capacity free, no late connection
- [x] 2.5 An exchange that never ends: answered at the 5 s mark (injected short), capacity still held until it ends
- [x] 2.6 A lane reused for a second host whose port refuses: prompt answer, capacity free, first host's connection closed
- [x] 2.7 Change `ConnectionTestLateBodySpec` as design P4 says, plus the late-response unit test
- [x] 2.8 Every P2 mutation is red, one saved output each, production code restored after each
- [x] 2.9 The P3 specs are green unedited; then the full backend suite in shards
- [x] 2.10 Write `outbound-clients.md` (D8)
- [x] 2.11 No file created or grown past about 400 lines
