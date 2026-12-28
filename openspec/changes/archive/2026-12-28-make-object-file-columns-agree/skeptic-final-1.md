## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Three tickets, one PR: HEL-2284, HEL-2266, HEL-2300. Reviewed commit 2c8a6623789d1cf5895c156543e17d9ea5fa5d78 against the live base
6240aa146ab286a43be3b70954845f6253cf0d4c (`resolve-review-base.sh`, exit 0). E = `.concertino/runs/HEL-2284/evidence/.concertino/scratch/HEL-2284`
in the main checkout.

### Gates (reused under the one-run-per-code rule)
- `gate-run.sh check` answers REUSE for `batch-full-0` to `-5` and `ci-checks` on this code (key 0733be3e44, equal to the key of HEAD that I
  computed). I read the six summaries: 1,566 suites, 16,708 passed, 0 failed, 27 canceled.
- My own run, three faults planted at once (`E/skeptic-fault-1.patch`, output `E/skeptic-fault-1.txt`): the sign-in mark removed from an `oauth2`
  request; `NotConnected` dropped from the registered texts; the text shortcut no longer counting the value. 17 tests ran, 7 failed, each for its fault:
  the 401 test, the two not-connected tests, the two message guards, both text-skip tests. The patch is reversed; the tree is clean.

### HEL-2284: CONFIRM
- **Same rows.** `/infer`, create, refresh and preview go through `withFileRows` (`ObjectStorageDriverCore.scala:138`), which reads `cap + 1` rows and uses
  `take(cap)`; a run (`fetchInUnit`) does the same with the same `storedRowCap`. The tests compare all five paths as one value, count the rows read at
  a cap of 120, and cover 120 and 121 rows.
- **Notice.** It appears only when a row past the cap was really read (`rows.size > cap`), and says nothing false: columns past the cap are not listed
  on any path. At exactly the cap there is none.
- **Shortcut.** `join` gives string for string with anything, so skipping the typing cannot change a type; presence is still counted. My fault shows the
  reference test notices when it is not.
- **Other modes** already used the cap; each is tested. **Cost** is measured and bounded by the row cap under unchanged file limits; the one miss (all-date
  file, +1.03 s) is disclosed and ruled on.
- **Refusals.** Every shared text that names a root selector (three in `JsonFlattener.detectColumns`, plus `TooWideMessage`) is mapped for `gcs`/`s3` in
  inference, preview, union, run and patch-set edit. REST texts are unchanged. The skill, schema and MCP comment agree with the code.
- **Seen in the app** with a faked create answer: the toast fits at 1280 light and 390 dark (`E/skeptic-shots/desktop-gcs-notice.png`, `phone-gcs-notice.png`).
  Not seen: a real over-cap bucket file in the browser; no live bucket exists.

### HEL-2266: CONFIRM
- **All surfaces.** On the running backend, with no grant: create `201` with the text as `fetchError`; preview, refresh, run and dry run each `422` with the
  not-connected text; the step preview shows it on the pipeline page (`E/skeptic-shots/desktop-pipeline.png`), and the Add source form shows it
  above Reconnect (`desktop-sheets-create.png`, `phone-sheets-create.png`). The scheduled run, the stored error and the editor of a shared pipeline are covered by the
  route spec through the real `ApiRoutes`.
- **Nothing private.** The texts are constants; the only variable is a position. Matching is on the whole text, so an upstream body holding one of ours stays
  unregistered. A `401` is replaced by the mark on the request, not by reading the reply, and stays one request.
- **Statuses.** `503` with `Retry-After` only for "unavailable"; `422` for everything a person must change, the empty-header case of a plain REST `header_row` source
  included (tested). `403`, `404` and `5xx` stay `502` and stay out of a run. No frontend or MCP code picks an action by these statuses. Skill and `GOOGLE-SHEETS.md` agree.
- Not seen: Google itself, and the revoked and 503 cases in the browser (route tests with fakes only).

### HEL-2300: CONFIRM
- **Forms kept.** Specs about sign-in, sign-up, sessions and sign-out are untouched, or pass `form: true` (hel1562; both hel1575 sign-out tests). The one
  other test that opens `/` through a switched helper keeps the form too.
- **Nothing checks less.** I read every changed line in `e2e/`: no assertion was removed or loosened and no timeout raised, and the contrast guard's
  own status check moved into the helper. After each switched sign-in I listed the test's next use of the page: an own navigation, a helper that opens a page, or API
  seeding. The focus guard was put back because its population changed, which is the right call.
- **No cookie value** in any message or log; the helper compares it in memory. A failing test's Playwright trace holds request headers, as it did with the form.
- **The helper is real:** the ordinary login endpoint, with checks on status, user and jar. No backend change.
- **Still open, by nature:** "pass on several CI runs" can only be shown by the PR's CI. Two local passes: 1,042 and 1,142 passed; the 2 failures of pass 2
  (`ERR_INSUFFICIENT_RESOURCES`) also occur on base.

### The combination
- `isLimitError` keeps both tickets' checks and #1608's file set is intact. No text of one ticket matches the other's.
- Test rules: no new browser test. The backend tests are in-process, each sees a named fault, and the heap measurement does not run in CI. The three `removed-tests.json`
  notes are true: each survivor covers the removed case and more.
- My two throwaway users were deleted by the run's teardown, the servers are stopped, and the probe spec is removed.

### Verdict: CONFIRM
HEL-2284 CONFIRM, HEL-2266 CONFIRM, HEL-2300 CONFIRM.

### Non-blocking notes
1. "Lower the source's row cap" cannot be done on a saved `gcs` or `s3` source: its config is not editable (`SourceConfigEditService.scala:69`), so the user must
   create a new one. Older multi-file texts say the same, and each new text also names something the user can do (shorter names, fewer fields). Worth settling before the flags go on.
2. If access was revoked at Google but the stored token has not expired, Add source shows "connected" with only Disconnect, so "reconnect" takes two steps for up to
   an hour. Disclosed in the design; HEL-2293 covers it.
3. On the HEL-2300 ticket, tick "several CI runs" only after CI has run them.
4. Seen in passing, not from this PR: at 390 px the Data Sources table's columns overlap (`phone-gcs-notice.png`).
