## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 2d3af5e07764b04dbd93621264e3577cbee544fa; live base from resolve-review-base.sh = 3306a9a56 (origin/main).

### What I verified (with evidence)

- **Spawn guard:** assert-cwd.sh READY, branch bug/dedupe-form-schema-fetch/HEL-2113.
- **Scope of diff** (`git diff 3306a9a56...HEAD`): new `formSchemaRequests.ts` (67 lines), a 12-line change to
  `FormPanelView.tsx` (295 lines total), a new jest file (124), a new e2e spec (74), plus change-dir artifacts. No
  existing test file and no `e2e/support` file was edited. Every file is well under 400 lines.
- **AC1 (find both call sites):** `probe.md` records paired dev/prod counts. Dev has 2 per form, production has 1 per
  form, and the instrumentation shows mount, unmount, remount with identical effect inputs. The second call is
  StrictMode's remount of the single `FormPanelView` effect. That is consistent with the code: the effect deps are
  `[config.dataSourceId, panelId, isFormOwner, retryToken]` and there is no other dashboard-path caller.
- **AC2, as amended by the owner's `dedupe-dev-double` ruling** (events.jsonl line 21, `answer_source: human`): the
  effect now goes through `acquireSchemaRequest`. That shares one in-flight promise per key (`dataset:<id>` or
  `form:<panelId>`), and each mount keeps its own `cancelled` flag. Refetch triggers keep their meaning:
  - a source, panel or ownership change produces a new key;
  - Retry gets a new request because the rejected entry is dropped on settle;
  - a new load gets a new request because a zero-ref entry is deleted after the microtask.

  The lifecycle is sound. A stale settle cannot delete a newer entry (identity check), a double release is a no-op,
  the sign-out reset is registered, and the session-reset guard suites pass.
- **AC3 (red first):** reproduced it myself in a throwaway detached worktree (since removed). I ran the new jest file
  against the pre-fix `FormPanelView.tsx` and got **2 failed, 2 passed**: the two StrictMode count tests are red and
  the two guards pass, as documented. The red .txt is committed (bb6eadf8e) before the fix commit (1e6a6f502).
- **Mutations (run myself, each reverted):**
  - M1, dedupe bypassed: 2 failed.
  - M2, zero-ref delete made unreachable: 2 failed.
  - M3, drop-on-settle removed: 1 failed with the Retry test alone. Across the whole form directory it fails 2, in
    the new file and in the existing `FormPanelView.test.tsx` Retry test.
  - M4 (my own), microtask deferral removed so the entry is deleted immediately: 2 failed. This proves the deferral
    is what makes StrictMode's remount rejoin the entry.
- **Green jest:** `src/features/panels/ui/form`, `src/shared/session` and `src/features/panels/test` give 18 suites,
  168 passed. The existing files pass unedited: owner, non-owner, counter files, and the InlineError + Retry test
  (the deleted-source error path). ESLint on the 4 changed files exits 0 with max-warnings 0. `npm run typecheck` is
  clean.
- **AC3 e2e count (dev build, lane DB, servers via start-servers.sh, then stopped):** ran
  `hel2113-form-schema-request-count`, `hel1819-form-live-region-gap` and `hel1784-editor-form-submit` as full
  files: **13 passed, 0 x 429**. The HEL-2109 guard log for the count-editor viewer shows `2 GET
  /api/panels/:id/form-schema` for 2 forms. The hel1819 heights-viewer run shows 6 for 3 loads, so 1 per form per
  load.
- **AC4 (owner, editor, counter, deleted source):** owner and editor are covered by the jest and e2e count tests.
  The counter form ("Widgets") is in the e2e fixture and its jest files pass. For a deleted source, the existing
  rejection plus Retry test passes, and M3 shows Retry is not served from a stale failure.
- **Production stays at 1 per form:** I did not re-run the prod build. I accept the evaluator's recorded re-measure
  (green-evidence.txt) because without StrictMode there is one mount, so `acquire` calls `start()` exactly once and
  the code path is equivalent. This rests on reasoning, not on a fresh measurement of mine.
- **UI judgment:** no rendered output, token or layout change (the diff touches only data loading), so there was no
  visual review to do.

### Verdict: CONFIRM

### Non-blocking notes
- Two owner-path forms bound to the same source now share one `/schema` request. The spec's "at most once per form
  panel" allows this, and the data is identical.
- A dashboard switch that unmounts one form and mounts another with the same key in a single commit would join the
  still-in-flight request. This is harmless: the request is in flight only, never a settled cache.
