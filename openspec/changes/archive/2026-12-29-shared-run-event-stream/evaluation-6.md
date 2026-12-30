## Evaluation Report — EVAL_CYCLES=2 (evaluation-6.md)

Reviewed commit: c5f09529229a4d1aa4f3e131da0c7cc282f99355. Since ca2aa14d9 only test files and `openspec/` changed: no product file differs.
Evidence (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/e6/`.

**The product is right in every case below. What fails is the proof: rules that matter have no test, and the map does not say so.** The missing tests are written and proven, so this is a copy, not a design.

### Phase 1: Spec Review — FAIL
- Rules of the ticket and the specs without a test that can fail: change request 1.
- `design.md`, "For HEL-2258", item 4, step node addition: true to the code.

### Phase 2: Code Review — FAIL
**The new tests of run 9 are good.** Each checks behaviour at the cheapest level that shows it, without a sleep; on this commit my clean runs passed (890 page tests in the affected files, 483 backend tests in 34 specs).
Two remarks: `SharedRunDefaultsSpec`'s last test reads the source text of the route group, so a mere re-format can turn it red; its first three repeat constants. Both are acceptable for numbers the owner decided.

**Attack on the map: 51 faults** (36 page, one at a time; 15 server, in two groups), in a throwaway worktree. Lists: `E/fe.out`, `E/be.out`, `E/patches.tgz`.
- Noticed: 15 on the page, 3 on the server (the column in the remembered key, a read place given back twice, a stream's subscription kept after its answer ended).
- Not noticed, and covered by the change request: 12 (10 page, 2 server).
- Not noticed, of no or little consequence: the other 21. They change nothing a user or the server can meet (for example the status list of a finished run: no other status ever has an end time; one cap value only; a stream that is closed a moment
  later anyway), or cost one needless read (a failed run also invalidating; a first load re-reading a schema; two re-reads of one schema).

### Phase 3: UI Review — N/A
No product code changed.

### `measurements.md`, "how much of the delay is this change's" — sound
The method is right: both times are taken with one clock on one machine, both sides are sampled every 50 ms, and the part before and after "rows readable" is separated. 549 and 540 card updates for 10 pipelines, 3 cards and
about 18 runs in 90 s means practically none was missed. The table agrees with the raw lines. Three wordings to put right, see the suggestions.

### Overall: FAIL

### Change Requests
1. **Add the two test files below, and the missing rows to `test-map.md`. No product change.** Both pass on this commit (7 and 2 tests, about 1 s and 1.6 s), and each fault turns its own test red (`E/new.out`).
   - `E/runSharing.rules.test.ts.txt` as `frontend/src/services/runSharing.rules.test.ts` (run Prettier on it; ESLint and the type check pass):
     - **Session cookie and CSRF header on both requests.** In production the page is on `helioapp.dev` and the API on `api.helioapp.dev`. Without `credentials: "include"` on `POST /api/run-reads` every
       joint read would be answered 401 there, while jest and the browser tests, which run on one origin, stay green. Without the CSRF header both requests are refused and the page falls back in silence, so the whole ticket is undone unnoticed.
     - **Leaving one pipeline doesn't end the other reads of the same request.** Else the cards that stay show an error.
     - **"Updates delayed" after 3 s in TOTAL**, also when each refusal is short (`Retry-After: 1`). Else the words never come: old data without a hint, which the ticket forbids.
     - The words stay while the other cause lasts, and go when a refused stream's pipelines are left.
     - **The 60 s re-reads and the changed-columns re-read are joined** (D12). Else 30 cards send 30 requests a minute more, of the 120.
     - Changed columns are read again when the first re-read failed.
   - `E/JointReadBoundsSpec.scala.txt` as `backend/src/test/scala/com/helio/api/routes/pipelines/JointReadBoundsSpec.scala`:
     - **The bucket never holds more than 200 after a rest.** Else an hour of quiet allows 72,000 reads at once: the owner's cap would be gone.
     - The body limit also holds for a body that names no length.

### Non-blocking Suggestions
- `measurements.md`, last section: "at most 2.5 s" is what was measured, not a bound (a slow joint read may hold the next refresh back for up to 10 s): write "2.5 s at most in these runs". "The table's second row can't show that wait" is not quite
  right: the 5,190 ms in the first run is that wait. Say too that a card that never showed a value would not appear in the figures, and that the count of updates shows this did not happen.
- `test-map.md`, "No test, and why": add that the list was made by a sweep and is not a proof of completeness.

### Critical Path
This FAIL is the last the budget allows. The one thing to do is copying the two files, running them and the light checks, and adding the rows to the map: no product code, no suite, no browser. My recommendation to the human: allow exactly that round. A new
sweep would again find some small rule without a test; after these 51 faults and the reviewer's 30, what is left open is not worth another one.
