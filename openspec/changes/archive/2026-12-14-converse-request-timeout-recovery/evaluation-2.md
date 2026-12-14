## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: 69f898e17ab6d3ecbebb45ef8862a656c70902d5 (cycle-2 delta 1f70b5304..69f898e17; the cycle-1 review stands
for everything outside it). Evidence: /home/matt/Development/helio/.concertino/runs/HEL-2038/evidence/.concertino/scratch/HEL-2038/eval2/.

### Phase 1: Spec Review — FAIL

- Cycle-1 Change Request 1 is addressed for the case it named.
  - Unit test: the executor's red reproduces. On a scratch copy of 69f898e17 with the cycle-1 `MessageComposer.tsx`
    restored, the new `MessageComposer.switch.test.tsx` fails on an assertion (`Expected: false, Received: true`,
    1 failed / 1 passed). Evidence: `red.txt`.
  - Live app (lane servers, converse forced to a network failure in-page, no model call): Conv A showed "The assistant
    is still working…" with the composer locked. After switching to Conv B, the composer was enabled with no status and
    no error. After switching back to Conv A, it still showed working and was locked.
- Both non-blocking suggestions were applied: schema `minLength: 1`, and a no-Origin 503 case that is green with no
  `Access-Control-*` headers.
- C7 is only partly honoured. One of the guards this cycle adds is not covered by any failing mutation (Change Request 2).

### Phase 2: Code Review — FAIL

Gates (my own runs on 69f898e17, all green):
- lint, format:check and typecheck: clean.
- `check:schemas` and `check:openspec`: clean.
- `npm test`: 1377 root tests and 12290 frontend tests passed.
- `npm --prefix frontend run build`: built. The executor did not re-run the build this cycle; I did.
- sbt (`nice -n 19 sbt -J-Xmx3g`, lane DB):
  - Shard 1 (assistant, CORS, ask): 91 passed, including the new no-Origin case.
  - Shard 2 (the wider shard the executor skipped: services.ask, RefinementWiredHostGate, InsightSeam, ApiRoutes*):
    272 passed.

My mutations of the new composer guards, each run against all 21 MessageComposer tests:

| Mutation | Change | Result |
| --- | --- | --- |
| mA | `sending = sendTarget !== null` (send state not scoped to its conversation) | 1 failed (killed) |
| mB | `setError` without the `shownIdRef.current === target` check | 1 failed (killed) |
| mC | success branch `if (true)` instead of `if (shownIdRef.current === target)` | 21 passed (survives) |

Issues:

1. **New defect: a settling send in one conversation unlocks a New-chat send that is still being created.**
   - Where: `frontend/src/features/assistant/ui/MessageComposer.tsx`, `finally { setSendTarget(null) }`.
   - The composer can now send in B while A is still recovering. When A's `handleSubmit` settles, its `finally` clears
     `sendTarget` unconditionally, which wipes B's in-progress target.
   - For an existing conversation B, the slice's `converseInFlight[B]` still keeps the composer locked.
   - For a New-chat send, B is still in its create step, which `converseInFlight` does not cover, so the composer
     unlocks mid-create. A second Send then creates a second conversation. This breaks the "no duplicate turns" AC
     and the spec's "refuse a second send".
   - Proof: a scratch probe (`EvalProbe2.test.tsx.txt`, log in `probe2.txt`) on the reviewed code:
     - cut off a send on conv-1, switch to the new-chat view, and send with `createConversation` still pending;
     - `PROBE create step before A settles: disabled= true`;
     - `PROBE create step after A settles: disabled= false` (expected `true`).
   - This could not happen before this cycle, because B was locked for the whole of A's send.
2. **The new success-path guard has no test that fails without it (mC above).**
   - Where: `MessageComposer.tsx`, `if (shownIdRef.current === target) { setMessage(""); setPendingSend(null) }`.
   - B is now usable while A recovers. Without this guard, a recovered A would wipe the draft and pending key the user
     is typing in B.
   - No test fails when the guard is removed (`mC.txt`). That breaks C7's "mutation-check each new guard".

### Phase 3: UI Review — PASS

- Playwright, 2 workers, lane servers and DB: `hel2038-converse-cutoff-recovery` and the stubbed palette spec
  `hel1575-dashboard-tabs-warm-and-palette-palette`, 6/6 passed.
- Live check: the conversation-switch behaviour is now correct (details in Phase 1).
- The only console error was the one my own in-page redirect caused.
- Layout is unchanged from cycle 1; the breakpoints were already checked there.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/assistant/ui/MessageComposer.tsx`, `finally` of `handleSubmit`: clear only this send's own
   target, for example by holding the object passed to `setSendTarget` in a local and using
   `setSendTarget((cur) => (cur === mine ? null : cur))`. The `onCreated` re-target must update that same local.
   Add a jest test, red first, shaped like my probe (`EvalProbe2.test.tsx.txt`):
   - cut off a send on conv-1;
   - `rerender` with `conversationId={null}`;
   - send with `createConversation` never resolving;
   - advance 310 s;
   - assert the composer is still disabled.
2. Add a test that kills mC. Cut off a send on conv-1 and switch to conv-2. Type a draft in conv-2. Let conv-1's poll
   return the matching key. Assert that conv-2's textarea still holds the draft. It must fail with the success-path
   guard removed.

### Non-blocking Suggestions
- `red-jest-cycle2.txt` records only the red. Recording the two claimed mutations next to it (as `mutations.txt` does
  for cycle 1) would save the next gate from re-deriving them.

### Critical Path (cycle 3 is the last execution cycle)
Both fixes are small and local to `MessageComposer.tsx` plus one test file. The backend, contract, recovery module and
e2e are all green and need no change. Fix Change Requests 1 and 2, re-run the MessageComposer tests and `npm test`, and
this should pass. Recommendation for the human: none needed unless cycle 3 regresses outside the composer.
