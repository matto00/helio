## Evaluation Report — EVAL_CYCLES=0 (evaluation-3.md)

Reviewed: `ba4a7c0a7634485e246480f1b2ce295a54d3e105` against `8b8e81df2a3cd93cd2851e53149d52e78d69dbe2` (`origin/main`, resolved live). New since evaluation 2: `ba4a7c0a7` only.

### Phase 1: Spec Review — FAIL

Issues:

- Owner decision 3 says that with a new query the user chooses what happens to the stored rows. The form can remove rows while "Keep them" is the choice on screen (change request 1).

Everything else in the commit does what it says.

### Phase 2: Code Review — FAIL

Issues:

- `EditSourceSettings.tsx:204-207`: `pending` holds a copy of the choice from the click on Save. The choice stays changeable while the state is read and while the confirmation is open, and the save sends the old copy.

**This is not new in `ba4a7c0a7`.** The copy was there at evaluations 1 and 2, and both missed it, mine included. This commit adds a second way in: the wait for the state on Save.

**The classification is true.**

- `SqlSettingsEdit.write` has one caller, `editedSql`. It is reached only after `findByIdOwned`, so a stranger's id and an absent id both end in the same `404`.
- The other refusals that come before that read look only at the request.
- The new route test fails with `403` when the owner check is taken out (`red-15-fault-stranger-sync.txt`).

**The recount on Save.**

- Rows that arrived after the form opened now raise the question, and nothing is saved until Save is pressed again.
- A failed read shows the error and saves nothing.
- A run that lands between the recount and the confirmation can still slip past. The rows are then kept, which is the safe side.
- The three jest cases that now wait still check the same request and the same sentences. The two new cases were shown red first.

**What I ran:** `EditSourceSettingsSqlSync.test.tsx`, 14 passed. I did not repeat the checks that ran on this code.

### Phase 3: UI Review — FAIL

Own Playwright script, seeded rows in `helio_hel2279`, 1280 px. Servers stopped, both ports free.

| Case | Result |
| --- | --- |
| Rows arrive after opening, double click on Save, state read takes 1.5 s | one read, button disabled, no save; the question appears and the focus is on "Keep them" |
| Remove, Save, then back to Keep with the confirmation open, "Save and re-read" | **"Keep them" is checked; `clearStoredRows: true` is sent; 5 rows become 0** |
| Remove, Save, then back to Keep while the state is read, "Save and re-read" | **the same: 5 rows become 0** |

No page errors. The confirmation does not say that rows are removed. Rows that no longer exist in the user's database can't be brought back.

Evidence, in `/home/matt/Development/helio/.concertino/runs/HEL-2279/evidence/.concertino/scratch/HEL-2279/eval-3/`: `look.cjs`, `look.txt`, `keep-checked.png`.

### Overall: FAIL

### Change Requests

1. `frontend/src/features/sources/ui/EditSourceSettings.tsx` and `useSqlStoredRows.ts`: what is saved must be the choice on screen.
   - Confirmation open: a change of the choice closes it (`setPending(null)`), so Save asks again with the right sentence.
   - State being read after Save: the choice can't be changed, or a change ends that save. Reading the choice after the wait is not enough by itself if the sentence is still built from the old one.
   - Add two jest cases to `EditSourceSettingsSqlSync.test.tsx`, red first: Remove, Save, back to Keep with the confirmation open; and the same while `stateMock` is still pending. Neither may send `true` while Keep is checked.

### Non-blocking Suggestions

1. The query has the same pattern: text typed while the confirmation is open is not in the saved patch. All source kinds have done this since HEL-1907, and no rows are lost. Closing the confirmation on any change of the form would fix both, if it stays small.
2. If the user is still typing in the query while the state is read, the focus jumps to the question when it appears. Rare, and nothing is lost.
