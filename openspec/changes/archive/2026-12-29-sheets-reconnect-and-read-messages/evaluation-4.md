## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit `835d5213525d8c2a76907cfd34ebe3c362582228` against the live base `bb2a5dafc`, above all section 6 of `tasks.md` (`6a23a63d8`) and both merges. Google and Twitch
were not called.

### Phase 1: Spec Review — FAIL

- Section 6 is done as planned, and `design.md` D3/D4 and the deltas say what the code does, but for one case.
- Issue: the delta says Reconnect SHALL be offered when the last Preview or Refresh on the page ended in a message that tells the owner to reconnect. A preview that fails before the
  Connector list has arrived is lost, and Reconnect does not appear (Change Request 1).

### Phase 2: Code Review — PASS

**The points I was asked to judge**

- *Many reads failing at once start one check.* Yes. `putIfAbsent` on one map per process claims the user's place before any work starts; later reads join and start nothing. The entry is removed before
  the check's future completes, so a read in between starts a check that finds a new token or no grant and asks Google nothing.
- *No read waits.* Yes. `RestSignInRepeat` starts the check and answers at once, so the permit, slot and rows claim are held no longer than for any failed read.
- *The check always ends.*
  - **Throw or failure:** clears the entry. `Future.delegate` covers a throw, a test covers both, and mutation 10 turns it red.
  - **Hang at Google:** ends by itself. `GoogleTokenClient` sets no limit of its own, but Pekko's client defaults apply: 10 s to connect, 60 s idle. The app config does not override them.
  - **What is left:** a reply that drips a byte a minute, or a dead database connection, would hold the entry longer. No user is stuck for good even then: when the stored token expires (at most an hour)
    the next read refreshes without looking at the map.
- *The new specs see the fault and are deterministic.* The committed red run is byte-identical to the runner's log: 6 refreshes instead of 1, and the other owner's read answered "busy". Mutations 9, 10 and
  11 each turn exactly their own test red. In the burst spec Google's stub answers only when all six requests are held, and the refresh stays open, so the count can't depend on speed. The permit spec
  depends on time in one way only: the refused read must finish within the 1 s permit wait. I ran both changed specs three times, and once more on a single CPU core: 36 passed each time
  (`eval4-specs-{1,2,3}`, `eval4-onecore`).
- *Both merges kept main's changes.* Yes. The tree of each merge commit equals what `git merge-tree` makes from its two parents, so nothing was edited by hand. `bb2a5dafc` is an ancestor of the
  head, and the diff against it lists only this ticket's files.
- *The two failures of the full backend suite are unrelated.* Yes. Neither the specs nor the code they test are in this diff.
  - `SqlRowReaderSpec`: a real race at a 20 to 60 ms deadline; it expects the abort to be recorded at the moment the read fails.
  - `S3ObjectSourceConfigEditSpec`: compares the order of two requests that were recorded as `b, a` instead of `a, b`.
  - Both classes pass alone on the same code (27 passed). I did not run them on main.

**Gates.** Accepted from the logs: 6 backend shards (16,896 passed, those 2 failed), jest (1,448 and 14,381), 51 browser tests, and lint, format, typecheck, OpenSpec, schemas and test rules on the merged head.
The second merge brought no application code, so the suites on `6a23a63d8` stand.

### Phase 3: UI Review — FAIL

Light at 1280 px and dark at 390 px, with a stored grant and the preview answer stubbed with the server's texts (`runs/HEL-2293/evidence/r4-eval-look.txt`):

| After a preview | Reconnect shown |
| --- | --- |
| no access | yes, in both |
| wrong tab | no, in both |
| no access, the Connector list arriving 2 s late | **no**, still not 5 s later; yes after previewing again |

There is no horizontal overflow. Screenshots in `/home/matt/Development/helio/.concertino/runs/HEL-2293/evidence/screenshots/`: `r4-no-access-light-1280.png`, `r4-wrong-tab-light-1280.png`,
`r4-no-access-dark-390.png`, `r4-wrong-tab-dark-390.png`.

### Overall: FAIL

### Change Requests

1. **`frontend/src/features/sources/googleSheets/GoogleSheetsConnectionNotice.tsx`: a failed read before the Connector list arrives is lost.**
   - **Cause:** the component returns `null` until the list is loaded, and only `GrantConnectionNotice` below it listens with `onSourceRead`. A failure reported before that reaches nobody.
   - **How likely:** narrow, and the user can get out by previewing again. A real preview is usually slower than the list. I first met it without any delay, clicking Preview as soon as the page
     showed it, with a stub that answers at once. It was there in the code I passed before; I missed it then.
   - **Fix:** listen from the moment the source's page is mounted. For example, `GoogleSheetsConnectionNotice` keeps the last failure itself and hands it down as the notice's starting value. Do not keep it
     in the module: it would then outlive the page.
   - **Test:** in `GoogleSheetsConnectionNotice.test.tsx`, red first: hold the Connector list, let a preview fail with the no-access text, then release the list; Reconnect appears.

### Non-blocking Suggestions

- `GoogleSheetsSourceFlowSpec.scala:240` uses `eventually` with ScalaTest's default patience of 150 ms for a chain of several database transactions. It passed on one core, so I don't block on it, but give it
  the 10 s of `GoogleSheetsRefusalSpec` while you are there.
- One line at `GoogleSheetsTokenProvider.checks` could say that the HTTP client's idle limit is what ends a hanging check.

### Housekeeping

Both servers were stopped, the temporary browser spec was removed, and its users were deleted from `helio_hel2293`. Nothing was written to the shared database. I ran the two backend specs four times instead of the one
small re-run you asked for, to judge whether they are deterministic.
