## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 6779ed8015d6d8b035f75ccfc173416c0de40fb0. The planning artifacts are untracked in the change dir.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/assistant-proposals-in-conversation/HEL-2043`.
I did not re-open the split (`split-a-b`, `escalation.answered` in `.concertino/runs/HEL-2043/events.jsonl`) or the in-conversation ruling.

### What I verified (with evidence)

#### Round-3 CR1, part 1: read the existing outcome before the stale check

D2 step 1a now reads the outcome for `(conversation, toolUseId)` after the step-1 checks and before the patch `checkStale`.
- If an outcome exists that is not a retryable `failed`, the route answers 409 with it and runs no further checks.
- The claim (step 2) stays the race guard.

That closes the failure case from round 3: Tab B, holding the old fingerprints, now gets the `applied` (or `applying`) outcome instead of `PATCH_SET_STALE`.

The spec adds the matching scenario: "A second tab sees the applied outcome, not a stale refusal".

#### Round-3 CR1, part 2: a resolve `Left` from the stale check

D2a now says a `Left` from the UUID guard or from resolve (400/403/404) is not answered at the stale check. It falls through to the claim and apply, and is recorded as a retryable `failed`.

I checked this against the code in `PatchSetApplyService.scala:84-97`. `apply` runs in this order:
1. the UUID guard;
2. `resolveAll`;
3. `staleTargets`;
4. `PatchSetApplyOnce.run`.

So a resolve `Left` comes back again from `apply` before any write. Two more facts from `PatchSetApplyOnce.scala`:
- It claims its own proposalId only inside `run`, after the stale check. A resolve `Left` therefore never touches the HEL-1522 claim.
- On any `Left` it releases its claim (`case left => releaseProposal`).

Both facts agree with D2a: "a patch-set `Left` other than `PatchSetAlreadyApplied` is retryable (claim released, no write survived)".

#### Round-3 CR1, part 3: the backend case and the mutation

Both are in Testing:
- the case "an applied patch set, then a second apply with the OLD fingerprints → 409 with the `applied` outcome (not `PATCH_SET_STALE`)";
- the mutation "move the step-1a outcome read after the patch stale check".

I checked that the mutation can really go red. Update fingerprints are computed from the target's editable state (`PatchSetTargetFingerprint.scala:17-32`). An applied update changes that state, so with the read moved after the stale check, the old fingerprints produce `PATCH_SET_STALE`. See non-blocking note 1 for the one way this can fail to go red.

#### Interactions with the rest of the plan

I checked step 1a against each of the parts named in the brief. None contradicts it.

- **`PROPOSAL_REPLACED` (step 1).** It still runs first. When a proposal has both an outcome and a later replacement, the answer is `PROPOSAL_REPLACED` and nothing is recorded or applied, so no exactly-once property is at risk. An older card has no actions (D8) and renders its outcome from the conversation response either way. Spelling out the precedence is non-blocking note 2.
- **The claim race guard (step 2).** It is unchanged. Step 1a is described explicitly as "an early answer only". Two requests can both pass step 1a; only one wins the `INSERT ... ON CONFLICT DO NOTHING` or the conditional UPDATE. The latch test still covers this.
- **Retry from a retryable `failed`.** Step 1a lets a retryable `failed` through to `checkStale`. A patch-set retry re-previews first (D2a, D9), so it sends fresh fingerprints, and the claim UPDATE (`WHERE status='failed' AND retryable`) still applies. If the retry is stale, it answers `PATCH_SET_STALE` and the existing retryable row is left as it was. That matches "nothing recorded".
- **Reject (D7).** Reject never runs `checkStale`, so it is unaffected. Its rules still agree with step 1a: replaced → 409 `PROPOSAL_REPLACED`; any outcome other than a retryable failure → 409 with that outcome.
- **A proposal already applied outside this route** (HEL-1522 claim held, no outcome row). The card's fresh re-preview passes `checkStale`. The claim then succeeds, `PatchSetApplyOnce` answers `PatchSetAlreadyApplied`, and the result is a terminal `failed`. This is consistent with D2a and with the spec scenario "A patch set already applied elsewhere is final".

#### Round-3 non-blocking notes

All three are folded in:
- D10 now cites `e2e/support/hel1585-document-never-scrolls.ts`.
- D2a says `checkStale` keeps `apply`'s order (UUID guard, then resolve, then stale).
- D2a says the second `resolveAll` costs reads but no live fetch.

#### Other checks

- **V159** is still free: `git ls-tree origin/main backend/src/main/resources/db/migration/ | grep -c V159` → 0.
- **Placeholders:** grep for `TODO`/`TBD` across proposal, design, tasks and specs returns no hits.
- **Earlier rounds:** I re-read the whole plan for anything left over from rounds 1-3. Every AC in Part A is still traced:
  - AC1: D8 and D9;
  - AC2: D1, D2, D5 and D6;
  - AC3: D4;
  - AC4: D10;
  - AC5: the server side for all four kinds, with the cards for pipeline and combined proposals deferred to HEL-2156 by the owner's split.

  The four folded notes are in D11. Schemas, the seam and RLS are in D3, Testing and tasks 3.6/3.7.

### Verdict: CONFIRM

### Non-blocking notes

1. The applied-then-old-fingerprints case must use a patch set with at least one fingerprinted `update` edit that really changes the target. Otherwise the mutation will not go red:
   - A delete-only set: under the mutation, resolve returns 404 and falls through to the claim, which still answers 409 `applied`. The mutation survives.
   - A no-op update: the fingerprint is unchanged, so the check is never stale.

   Record which edit the case uses.
2. Step 1 (`PROPOSAL_REPLACED`) runs before step 1a. A superseded proposal that already has an outcome therefore answers `PROPOSAL_REPLACED`, not 409 with the outcome. The spec states both rules without saying which wins, and the code order settles it. One sentence in the spec requirement would make this explicit. No behaviour changes, because older cards offer no actions.
3. If a patch target is deleted by someone else, every retry records another retryable `failed` (404) and the re-preview fails too. The person can still Reject. This is acceptable, but the card's retry path needs to handle a failing re-preview (it should show the preview error, not loop).
