## Evaluation Report — Cycle 7 (evaluation-7.md)

Reviewed commit: `fd8c25fcbbd6648d55c8847124f2f5dd9bb452fc`. Live base: `5743ea1848e2ac52683f5492f1da7d14f9f601a8`.
Scope: the critical path of evaluation-6 only, plus the merge of origin/main.

### Phase 1: Spec Review — PASS
- Both change requests of evaluation-6 are done. The corrected `step-delete` row, the corrected sentences in `refresh-matrix.md` and the
  new D8 text match what I saw, except the three wording points under "Non-blocking".

### Phase 2: Code Review — PASS
- **Merge f617c7ae4.** The one conflict (`ApiRoutes.scala`) keeps both constructor parameters, each with its default, and both are wired.
  V160 and V161 are both present and the migration specs pass.
- **Gates, fresh, all exit 0:** lint, format:check, typecheck, 14 `check:*` scripts, frontend build.
- **jest:** 365 suites and 3971 tests passed (`features/pipelines` and `features/assistant`). I did not run the full jest suite.
- **Backend, fresh:** 50 suites, 459 tests, 0 failed, 0 cancelled (proposal outcome, RLS guard, outcome RLS, owner-FK, email
  verification, migrations). The full backend suite was not run; CI covers it.
- **Mutations, one at a time, each restored** (58 tests in 12 suites):

| Behaviour removed | Result |
|---|---|
| Discard of a stale draft reads the saved pipeline | 5 red |
| The read after a save settles | 1 red |
| A change landing during a save is recorded | 1 red |
| The notice stays when Discard's read fails | 2 red |
| A normal Discard makes no read | 1 red |
| The read after a refused "Discard draft and undo" | 1 red |
| Desktop header wired to the new Discard | 0 red in jest. The default e2e cell "then Discard (desktop)" drives it; not run under this mutation |

So the executor's tests do fail when the behaviour is removed, not only when a function is missing.

### Phase 3: UI Review — PASS
e2e: 58 passed and 82 opt-in cells skipped in the default hel2043 run (the card specs run at both widths and themes). With the grid
switched on, 16 of 16 selected cells passed: the exits, both Discard surfaces, and all `step-update` and `step-delete` cells.

| Probe in the running app | Result |
|---|---|
| M1, save SUCCEEDS (200 held 8 s, apply lands meanwhile) | Page 77, server 77, no notice, no draft. The success case has no jest test, but it works |
| M1, save REFUSED (409) | Draft kept, notice shown |
| M5 (assistant apply, Discard) | Page 77, notice gone, exactly 1 read; a new edit then saves |
| M6 (other client's edit, save refused, Discard) | Page 77, notice gone. Better than in cycle 6 |
| V3 (save over a stale draft, Reload) | Refused with the notice. Reload clears it and keeps the draft over the new base |
| Rows 4, 5, 7 (read fails; new edit during a late read; read still out) | As the table says |
| Row 16 (the draft edit undone by hand) | Notice stays, as the table says |
| Row 13 (undo refused, network up) | 409, page shows 77. Reachable: it needs the page's own "Saved." toast and a newer draft |
| Normal Discard, desktop and phone | No API request, draft gone, no notice |

Rows 9 and 17 were not driven. Discard is disabled while a save runs, so a user cannot normally reach row 9. Row 17 is covered by jest on
the real hook.

**"Discard draft and undo", undo refused AND the follow-up read fails.** Confirmed: the old step (11) stays, the server has 77, and the
only notice is "Undo was refused, nothing changed: ...". Going offline at that click does the same, because one cause fails both
requests. **LOW, not blocking.** It needs an own save with its toast still open, a newer draft, an assistant apply, that undo, and a
network failure in the same seconds. No data is lost: the next save was refused with the stale notice (driven). Read, not driven: the
same undo after another client's edit does not set the flag that triggers the read, so without the assistant the old steps stay even
with the network up.

### Overall: PASS

### Non-blocking Suggestions
1. `refresh-matrix.md` row 13 and D8's "no way out leaves the old steps on screen without the notice" are not true for the case above.
   Either say so, or show the stale notice when that read fails.
2. `refresh-matrix.md` row 18 says the page shows the not-found state. When the pipeline was deleted by another client, the page kept
   the old steps with the stale notice for the 2.5 s I watched. Nothing is hidden, but the wording is wrong.
3. Row 21 can now say "driven". A jest case for a save that succeeds would pin it.
4. `ApiRoutesTree.scala` is 401 lines after the merge (384 on main, 399 on the branch before). The limit is "~400", so I do not call it a
   violation, but the next line added should come with a split.

### For a follow-up ticket, NOT part of this verdict: a deleted panel blocks saving other panels
Run with no assistant involved. Panels A and B each have a staged title; A is deleted with the page's own Delete.

| Step | Request | Server title of B | What the user sees |
|---|---|---|---|
| Save now | 404 (batch holds A and B) | old | "Failed to save panel changes."; B's new title on the card; "Unsaved changes" |
| Save now again | 404, same batch | old | same |
| Next auto-save | 404, same batch | old | the toast for about 4.5 s, then only "Unsaved changes" |
| Further edit on B, Save now | 404 (A is still in the batch) | old | same; the card shows the further edit |
| Reload the page | none | old | the browser's leave-page warning; then B's OLD title and no message |
| New edit on B after the reload, Save now | 200 | new | saved |

- **B's edits are never saved, and a retry never helps:** A stays in every batch. A reload clears the block but loses the edits.
- **What the user is told:** that saving failed, never why, nor that retrying cannot work.
- **It loses data. This branch did not cause it** (evaluation-6 O2 and O3 show the same 404 without the assistant). It does not block
  this ticket. An assistant patch that deletes a panel reaches the same state (O1).

### Evidence notes
- Probe spec: `/home/matt/Development/helio/.concertino/scratch/HEL-2043/eval-probe/cycle7.probe.spec.ts`; results `eval7-*.json` and the
  mutation patches are in the parent directory. Scratch, not persisted; the observed values are quoted above.
- One probe (phone Discard) first failed on my own selector and was corrected and rerun.
- Two slips against the "no redirected or piped runs" rule: the mutation runs merged stderr into stdout (`2>&1`), and `check:scala-quality`
  was first run through a pipe, then rerun without one. The cited result is the plain run.
- Servers stopped, ports 7475 and 10382 free, test users deleted by the recorded-id teardown, worktree clean except this report.

## Delta at 203d910d2

Reviewed commit: `203d910d2088821086bd31a04f35e765f1e9a585`. Scope: only `fd8c25fcb..203d910d2`. No servers were started.

### Overall: PASS

| Check | Result |
|---|---|
| Scala move | Same behaviour. `AssistantProposalOutcomeService.wired` passes the same arguments in the same order, the same name lookups and the system clock. It is called once, at the same place, and that one instance still serves both the conversation routes and the outcome routes |
| `ApiRoutesTree.scala` | 392 lines (`wc -l`), from 401 |
| Backend | `Test/compile` ok; 8 suites, 42 tests, 0 failed |
| Draft-save jest suites | 15 suites, 67 tests, all passed |
| Read in the `finally` removed | 2 red: the refused-save case and the new "is read when the save SUCCEEDS" case. Restored |
| lint, format:check, typecheck, check:scala-quality | exit 0 |
| Corrected sentences | Rows 18 and 21 are true. Two statements about the exception are not, see below |

Wording, non-blocking (no code change, no data loss):

1. D8 and `refresh-matrix.md` say there is ONE exception. There is a second (read in the code, not driven). When Save & run is refused as
   stale because of another client's edit, only the local notice is set, not the draft flag. "Discard draft and undo" looks only at the
   flag (`confirmUndoWithDraft`), so if that undo is refused nothing is read: the old steps stay with only the undo message, even with the
   network up. The next save is still checked against the saved pipeline and refused, so nothing is lost. No assistant is involved.
2. Row 13b and the closing paragraph say the double failure is "not driven". I drove it in cycle 7 (see above). "No jest test" is right.
