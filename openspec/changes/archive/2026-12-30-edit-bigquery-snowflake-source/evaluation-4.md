## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit: e27846f9b62741e232a9934f522f358671565dff. Scope: the merge 03c772f90 and the fix 614ed5ddd, 3f93d3027, e27846f9b.

### Phase 1: Spec Review — FAIL

- The merge is clean: an empty `--remerge-diff`, and the API contract skill holds exactly both sides' changes. It is the only file both sides changed.
- The fix does what my evaluation-3 suggested: after a 5xx or no answer the list is fetched again, and a reopened form shows the stored query. A
  refusal still fetches nothing. D6a has the sentence.
- But the fix makes a new fault (change request 1), and the same fault was already there after a re-read. "Typed text is kept" does not hold.

**My own errors.** The suggestion in evaluation-3 led to this fault. Evaluation-2 said that typed text stays "also when the list fetch fails": that
probe rendered `SourceDetailPanel` alone, not the page around it, so the statement is wrong.

### Phase 2: Code Review — FAIL (same issue)

- Reused for this code: lint, format, test, build, typecheck, schemas, openspec, test-rules. The full backend suite was still running and is
  not judged here. I started no sbt and changed nothing in this worktree but this report.
- Spot check, run by me: 15 related frontend suites, 190 tests passed.
- The red run is red for the stated reason: two cases expected `SELECT 99` and got the old `SELECT 2`. The case marked GUARD passed there, as a
  guard does. It has no recorded fault, so I made one (`.unwrap()` on the list fetch): only that case failed (1 of 23).
- Probe through the real `SourceDetailPage`, in a throwaway worktree that is removed again: type a query, then every request fails with a network error.

  | Action | c0ea52ae1 | e27846f9b |
  | --- | --- | --- |
  | Confirmed save | form open, typed query kept, error shown | "Couldn't load sources", form and typed query gone |
  | "Re-read columns" with an unsaved query | page replaced, typed query gone | the same |

### Phase 3: UI Review — N/A

Not repeated; no markup or style changed. The fault above was shown through the real page in jest.

### Overall: FAIL

### Change Requests

1. `frontend/src/features/sources/state/columnReadsSlice.ts`: a failed `fetchSources()` sets the list's status to "failed", and
   `SourceDetailPage.tsx:44` then replaces the whole page, open form included. A lost connection makes the save (or the read) and the list fetch fail
   together, so the usual case of "no answer" throws away the query the user typed, and the save's error is not seen.
   Fix: in this file, fetch the list so that a failure leaves the loaded list and its status as they are. For example, one helper that calls the
   service's `fetchSources`, dispatches `fetchSources.fulfilled` with the result, and ignores an error. Use it in all three places (after a re-read, after a
   save, after a save without a refusal), and leave `SourceDetailPage` and `sourcesSlice` alone, because other pages use them.
   Tests, through `SourceDetailPage`: with every request failing, the form stays open with the typed query and its error, once for a confirmed
   save and once for "Re-read columns". The present GUARD case can become the first of them. The probe is in scratch as `eval4-probe.tsx`.
   This is frontend only, so the running backend suite stays valid.

### Non-blocking Suggestions

None.
