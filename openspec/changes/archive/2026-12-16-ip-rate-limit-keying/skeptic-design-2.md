## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 402e30e4e991a1c568c6be9e361444662ac1b898 (planning artifacts are untracked in the worktree).

### What I verified (with evidence)

Round 1 change requests:

| # | Result | Evidence |
|---|---|---|
| 1 first window | Resolved | D5 and the spec give the same rule (WARN at once on the first longer chain before any matching one; window = 10 min AND 20 requests; half is the threshold). Scenarios now carry request counts. "Confirmed never cancels an ERROR" is in D5 and in task 4.2's scope. |
| 2 post-deploy key check | Mostly resolved | It now tests the key, and no account is created. Its pass/fail rule is not reliable with two instances: change request 3. |
| 3 non-public ranges | Resolved | Explicit list, identical in D2 and the spec; `%` rejected before parsing; documentation ranges public; the peer source uses the same rule, so gateways are not one shared bucket. |
| 4 /48 budget | Added, but with a new defect | Change request 1. |
| 5 share viewer | Resolved | D6, spec, tasks 3.2 and 5.4 agree. `usePublicPanelData.ts:128` does say "Failed to load data." The delta does not contradict `public-dashboard-panel-content` "existing denial semantics", which is about token failures only. |

Also checked:
- `InMemoryRateLimiter.tryAcquire` increments the count on refused requests too, and never removes an expired key.
- `ApiRoutesTree`: the general wrap is outside every `/api` branch and inside the CSRF check. D6 and task 2.5 fit it.
- `authSlice.ts`: login, register and MFA verify already show the server's `message`. The D6 claim holds.
- `cd-backend.yml` uses `--update-env-vars`; `deploy-backend.sh` uses a replacing `--set-env-vars`. Both need the variable, as D8 says.
- The `google-oauth-login` delta keeps every existing scenario. `openspec validate` passes; `--strict` only warns about task numbering.

### Verdict: REFUTE

Three narrow defects, all in the revised or privacy text. Each is a short edit; the approach stands.

### Change Requests

1. **T5: checking the /48 first lets one machine lock out its whole /48.** The rule is "/48 checked first so a refusal creates no /64 key".
   Nothing says that a request then refused by its own /64 is not charged to the /48, and with the repo's existing counting it is. One client that stays
   in one /64 and keeps sending after its 429 spends the /48 budget by itself: 160 `register` calls an hour, 400 `sign_in` calls in 15 minutes. Every other
   /64 in that /48 is then refused. A /48 can hold many unrelated customers (providers hand out /56 or /64 blocks, and a phone usually has one /64), so this is
   the shared-bucket lockout the ticket forbids, available to one ordinary client with a retry loop.
   Required: only a request its /64 admits is charged to the /48. For example: refuse on an existing exhausted /64 key first, then charge the /48, then charge or create
   the /64, as one atomic step in `BoundedRateLimiter`. This keeps "a /48 refusal creates no /64 key" and the 160-keys-per-/48 arithmetic in D4.
   Update D2 T5 and the spec. Add a scenario and a matrix row: one /64 sends more than 8x the limit, then a second /64 in the same /48 is still served (red against /48-first charging).

2. **D4 against D8: "held in server memory for at most an hour" would be false.** D4 drops expired windows only "when full" (20,000 keys per policy). A normal instance never fills, so an
   address stays in memory until the process ends, possibly days. The public privacy page would then state something untrue, and an acceptance item of the brief is that it stays true.
   Required: either expired windows are removed on a schedule, independent of fullness and of traffic, with a stated bound that the page's wording covers (and a
   test with the injected clock), or the page's wording describes what really happens. Put the same rule in D4, D8, the "bounded and private" requirement and task 2.2 or 3.3.
   If it is a sweep, note that an access-only sweep does not hold when traffic stops, and that the longest window (1 h) plus the sweep interval is more than "an hour".

3. **D5 runbook steps 2-4 can give the wrong answer with two instances.** Step 2 stops at the first 429, when possibly only one instance's budget is used up. Step 3 from A can then land on the other
   instance, get a non-429, and tell the operator to switch limits off although the key is right. Step 4 from B can land on the other instance and pass although the bucket IS shared, which is the failure this check exists to find.
   Required: state a rule that holds for two instances. For example: step 2 continues until about 10 refusals in a row, step 3 and step 4 each send about 10 calls; step 3 passes only if all are 429, step 4 only if none is.
   Adjust the "at most 41" count to match.

### Non-blocking notes

- **Connector completion page.** `ConnectorCompletionPage.tsx` turns any failure, a 429 included, into "This completion link is invalid or has expired. Ask for a new one." It is the same kind of false statement as the share viewer
  had, on another credential-less page. It needs more than 1200 requests a minute from that address, so it is rare. Either give it the same temporary message or list it in D6 as an accepted residual. The final gate will otherwise find it.
- Spec: "with an invalid count anywhere" does not say that `0` counts as unset, as D3 does. One phrase fixes it.
- State that a request with exactly N entries whose trusted entry is unusable logs only the ERROR, not "confirmed".
- D5 says the first-longer WARN means "never silent". An instance that first sees one direct request and then 19 through a new load balancer is silent until its window closes. The softer wording is "unless it has already seen a matching chain".
- `tasks.md` has all five groups under one `##` heading, hence the `--strict` warnings. `## 2. Backend` and so on clears them.
- Still open from round 1: update the Purpose text of `rate-limiting-directive` at archive. Add it to a task so it is not lost.
