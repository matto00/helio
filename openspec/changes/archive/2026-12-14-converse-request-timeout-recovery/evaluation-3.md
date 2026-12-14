## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed commit: b3d016ccaede1ec5b32f11bff593948fb2cb7bb7. This cycle's change is 69f898e17..b3d016cca: `MessageComposer.tsx`, `MessageComposer.switch.test.tsx` and `red-jest-cycle3.txt`. Nothing under `backend/`, `schemas/`, `infra/` or `.github/` changed this cycle. The cycle-1 and cycle-2 reviews still stand for everything outside this change.

Evidence: /home/matt/Development/helio/.concertino/runs/HEL-2038/evidence/.concertino/scratch/HEL-2038/eval3/

### Phase 1: Spec Review — PASS

- **Evaluation-2 Change Request 1 is fixed.** Each send keeps its own marker (`mine`). The `onCreated` callback re-targets that same marker. The `finally` block now clears the shared send state only when it still holds this send's own marker: `setSendTarget((current) => (current === mine ? null : current))`. So one conversation's settling send can no longer unlock a New-chat send that is still being created, and no duplicate conversation is possible.
- **Evaluation-2 Change Request 2 is fixed.** A new test checks that a draft typed in conv-2 survives conv-1's send completing successfully.
- **Ticket acceptance criteria, the owner ruling and constraints C1–C11** are still satisfied, as verified in cycles 1 and 2. C7 (every new guard is covered by a mutation test) is now fully honoured; see the mutation table below.

### Phase 2: Code Review — PASS

**Red test reproduced.** I ran the new tests against the cycle-2 `MessageComposer.tsx`, in a scratch copy of b3d016cca. Result: 1 failed, 22 passed (`red-cycle2code.txt`). The failing test is "keeps a New-chat send locked while it creates its conversation, after another send settles", and it fails on an assertion. This matches the executor's `red-jest-cycle3.txt`.

**Mutations.** I applied each mutation myself, ran it against all 23 MessageComposer tests, then reverted it. Every guard is killed by the test written for it:

| Mutation | Code change | Result | Failing test |
|---|---|---|---|
| mFinally | `finally` calls `setSendTarget(null)` unconditionally | 1 failed | New-chat lock |
| mSuccess | success branch condition replaced with `if (true)` | 1 failed | conv-2 draft survives |
| mScope | `sending = sendTarget !== null` (not scoped to the conversation) | 2 failed | conv-2 usable; New-chat lock |
| mError | `setError` called unconditionally | 1 failed | conv-2 free of conv-1's error |

The unmodified code passes all 23 tests (`green.txt`).

**Gates, my own runs on b3d016cca:**
- Lint, format check and typecheck: pass.
- `check:schemas` and `check:openspec`: pass.
- `npm test`: 1377 root tests and 12292 frontend tests pass.
- `npm --prefix frontend run build`: succeeds.

I did not re-run sbt this cycle, because there is no backend change since cycle 2. In cycle 2 the backend shards passed 91 + 272 tests on the same backend code.

**Code quality.** The change is small and local, and the comments explain why the per-send marker exists. `MessageComposer.tsx` is 229 lines and the switch test file is 116.

### Phase 3: UI Review — PASS

Playwright run on the lane servers and lane DB, 2 workers, with stubbed model calls: `hel2038-converse-cutoff-recovery` and `hel1575-dashboard-tabs-warm-and-palette-palette` passed 6/6.

The conversation-switch behaviour was checked live in cycle 2, and this cycle does not change what it renders.

### Overall: PASS

### Non-blocking Suggestions

- If a user re-sends in conv-1 after switching away and back while conv-1 is still recovering, that re-send is already blocked by `converseInFlight[conv-1]`. No change is needed; this is noted only so a future refactor of the in-flight map keeps that lock.
