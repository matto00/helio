## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `cbed67948f192a7ecdb87412352a617f30f29187`, live base `a894a79a178eb8407c91b28dc2d2ff9faaebc720`.

Every gate is green, and the skeptic's three defects are fixed on the paths it reported. My live probes found two more
cases of the same defect class as skeptic CR1: the server applied the patch set, but the app keeps showing the old state
until a reload. Both reproduced in two runs out of two.

### Phase 1: Spec Review — PASS
- Planning artifacts match the code (design D2, D3 and D8, and task 5.4, are aligned).
- V159 is still free on origin/main.
- Part B (HEL-2156) was not held against this change.

Issues: none at the level of the written spec. The spec does not say how the store refreshes after an apply, so the two
defects below are recorded under Phase 3.

### Phase 2: Code Review — FAIL

Gates, all run fresh on the merged tree by me:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, and 19 `check:*` scripts | all exit 0 |
| jest | 1377 root + 12549 frontend, 0 failed |
| frontend build | ok |
| backend `testFull`, shards 0 to 5 | 1703, 1998, 1904, 2133, 3043, 2414 passed; 0 failed |
| e2e hel2043 (3 specs) + hel2042, 390 and 1280, light and dark | first run 48 of 50, rerun 50 of 50 |

- Backend: 16 tests were cancelled. The ones I opened (shards 0 and 1) are measurement specs gated on an environment
  variable.
- First e2e run: the two failures were a hel2042 dashboard summary at 1280 light and a hel2043 dashboard failed-apply at
  390 light. Each timed out waiting for an element. The saved traces show `net::ERR_NETWORK_CHANGED` on Vite module
  requests, so the page never finished loading. I read that as a network change on this machine, not a product failure.
  I did not identify what changed the network.
- File sizes: the only changed source file near the budget is `ApiRoutesTree.scala`, 399 lines (382 at base).

Issues:
1. `refreshAfterApplied` (`frontend/src/features/assistant/ui/proposalCard/useRefreshOnApplied.ts`) acts only on
   `outcome.links`. A delete is recorded in `notes`, not `links`, so a deleted resource never reaches the store. See CR1.
2. `useRefreshOnApplied` treats an outcome as fresh only if this card instance saw the transition. An apply that settles
   while the card is unmounted is never fresh, so a stale loaded dashboard is never refreshed. See CR2.

### Phase 3: UI Review — FAIL

What the request asked me to verify:

| Item | Result |
| --- | --- |
| Panel rename applied, link followed, Undo both ways | works (e2e) |
| Panel create and delete on the loaded dashboard, link followed, Undo on the dashboard and in the conversation | works (my probe A; the committed e2e covers only a rename) |
| Dashboard applied through a 409 or the poll opens as a dashboard | works (e2e) |
| Undo toast only for this tab's own click | works (e2e, jest; my probe E: lost response settled by the poll gives no toast, and the link shows the rename) |
| Failure reason beside the buttons at 390 and 1280, inline and full size | works (e2e; inline screenshots viewed at 390 dark and 1280 light) |
| Link-name lookup that throws keeps "applied" | fixed, with a red run |
| 12px touch gap, failure text, `extractProposal` removal | done |
| HEL-2134 merge | works: undo of a rename on a stored blank title restores "Untitled Panel" (my probe G) |

Defects found:

1. **A dashboard deleted by a patch set stays in the dashboard list (probe D, 2 of 2).** Normal path, no timing involved.
   Apply a patch set that deletes another dashboard. The card reads "Applied / Deleted dashboard Doomed board" and
   `GET /api/dashboards` no longer returns it. Navigate in-app to a dashboard: "Doomed board" is still listed. Only a
   reload removes it. The review page this card replaces does not have this gap: its `applyPatchSet` thunk calls
   `invalidateAffectedState`, which dispatches `dashboardRemoved` (`patchSetsSlice.ts:207`).
2. **An apply that settles after the reader leaves the conversation leaves the loaded dashboard stale (probe C, 2 of 2).**
   I delayed the apply request by 4 s, clicked Apply, then navigated in-app to the dashboard. The "Applied." toast with
   Undo appeared there, but the panel kept its old title. Going back to the conversation and following the outcome link
   still showed the old title. Only a reload showed the rename. `useOnApplied.ts` keeps its toast open on purpose for a
   reader who has left, so leaving is an expected path.

### Overall: FAIL

### Change Requests

1. **Reflect deletes in the store.** When a patch outcome becomes applied, remove each deleted dashboard from the store
   with `dashboardRemoved`. The ids are in `proposal.input.edits` (`op: "delete"`, `target.kind: "dashboard"`,
   `target.id`). Do the same for this tab's 200, a 409 and the poll. From reading the code, pipeline and data source
   deletes have the same gap, because `fetchPipelines` and `fetchSources` run only when a link of that kind exists; I did
   not probe those two. Refetch them when an edit deletes one. Add a jest case per kind and an e2e that applies a dashboard
   delete and checks the list without a reload, each red first.
2. **Refresh when the card is not mounted.** Move the refresh off the card's lifetime, for example to a store listener on
   `outcomeRecorded` and on the conversation responses that seed outcomes, firing when a stored outcome changes to
   `applied`. Two cases must work: the answer arrives after the reader left (probe C), and the reader leaves while the card
   shows "Applying…" and returns after it settled. I read the second case from the code and did not run it. An outcome that
   was already applied when first loaded should keep today's behaviour. Add a jest case for an unmount before the answer
   and an e2e with a delayed apply response, each red first.

### Non-blocking Suggestions
- Add panel create and delete to the follow-link e2e; today only jest covers them.
- The full-size dialog's failure placement has no red run, as the executor disclosed. Its e2e assertion passes and is a
  guard, not red-first proof. Record a mutation for it if that file is touched again.

### Evidence and process notes
- `skeptic-cr-e2e-red.json`: 6 of 6 red. Five fail on the defect itself. The "Undo in the conversation" test there failed on
  an ambiguous locator, and `skeptic-cr-e2e-red-undo-in-conversation.json` supplies the valid red for it.
- `skeptic-cr-jest-mutation-refresh-red.json`: 5 of 5 red. "Does not fetch the panels of a dashboard that is not the loaded
  one" went red on its precondition, not on its negative claim, so that claim has no red proof.
- `skeptic-cr-backend-links-lookup-red.txt`: 2 red, then 3 green.
- `skeptic-cr-backend-shard-green.txt` is a 1817-test subset. My six shards above are the full backend run.
- The executor's use of redirects on some test runs broke lane rule C2. I reproduced the green results without them, so the
  results stand.
- My own slip: in cycles 1 and 2 I also redirected my test runs to log files, against C2. No cycle 3 test run used a
  redirect or pipe.
- Probe source: `/home/matt/Development/helio/.concertino/scratch/HEL-2043/eval-probe/cycle3.probe.spec.ts`. The servers are
  stopped, and the throwaway users from every e2e and probe run were deleted.

### Critical Path
This is the last budgeted execution cycle.

1. CR1 comes first: it happens on every dashboard delete, with no timing involved, and is a regression from the review page.
2. CR2 shares the same code and is best fixed in the same change.

**Recommendation for the human:** allow one more short cycle. Both fixes are in the frontend refresh code; the backend,
schemas and migration need no change. The re-check can be limited to the frontend gates, the hel2043 e2e and probes C and D.
If another cycle is not wanted, CR1 should still block the merge. CR2 needs a slow apply and a reader who leaves, so it
could be accepted knowingly.
