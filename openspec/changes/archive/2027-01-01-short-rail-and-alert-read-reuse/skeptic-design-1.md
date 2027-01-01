## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `e91dc6f98261eebf01cf19d0471b787034a3cb3a` plus the untracked change directory. `prior-reports.sh`
answered `READY count=0`. D2 was not judged (it is with the owner).

The approach is sound and the root cause is proven. Three gaps in the plan need an edit; none changes the approach.

### What I verified (with evidence)

- **Cause of the missing label: confirmed.** I recounted `probe1/requests.txt`. Rows 1-5 are not charged to the user,
  and rows 66, 80 and 126 are `/sample` calls the test answers itself. So row 128 is charged request 128 - 5 - 3 = 120,
  and rows 129-139 are 11 answers of 429, `/pipelines/:id` and `/steps` among them. `InMemoryRateLimiter` is a fixed
  window per key, as stated.
- **The 114: confirmed.** 14 charged non-inbox requests before the first pipeline page, and 8 pages x 13 minus 4
  `/sample` calls answered by the test = 100. One read per open gives 114 + 9 = 123, so removing only the StrictMode
  duplicate is not enough. Three reads give 117.
- **Rail numbers: confirmed** from `rail-before.txt`. At 476 (list open) 16 px are free, so the normal rail needs 460.
  With "Expand list" the need is 508. Compact: 388 + 8 padding + 4 logo margin = 400, and 428 + 12 = 440. Dark = light.
- **The active wash follows the new spacing.** `useIndicatorSlide` measures after every commit and on container resize,
  which covers both the height query and the `app-rail--with-expand` class.
- **The sign-out path exists.** `clearAuth` runs `runSessionResets()` (`store.ts:65`), and `sessionResetGuard.test.ts`
  covers listed storage keys. A successful reload does not run it.
- **The 440 px height query precedent** exists (`PipelineMobile.sideways.css:10`).
- **The `since` rule loses no alert** between page opens under 30 s: it starts at the kept read's `asOf`.

### Stated selection criterion

Rail: "Not taken: a fluid `calc()` from `100dvh` (sub-pixel positions, arithmetic in place of tokens); `:has()` for the
button (the class is explicit and testable); scrolling inside the rail (the owner chose spacing)."

Inbox check: "So one read per open is still too many for this test: 114 + 9 = 123."

### Verdict: REFUTE

### Change Requests

1. **D3 and D4 contradict each other, and D3 as written leaves the release blocker red.** D3 uses the kept entry only
   "when the document has no `since` yet" and otherwise does "exactly as today, the first read at once". It also sets
   `documentSince` from the entry. `documentSince` is module state, so it survives the StrictMode cleanup
   (`main.tsx:117`; the failing test runs on the dev server). The second effect run then finds a `since`, takes the
   "otherwise" branch, and its 0 ms timer is not cancelled. Each page open still sends one read: 114 + 9 = 123 of 120,
   not the "at most 3" D4 promises.
   - State the rule so a second effect run in the same document keeps the wait. For example: decide the wait from the
     kept entry whenever it is usable, and set `documentSince` only when it is null. Also say what a real in-app
     remount of the shell does.
   - The planned case "StrictMode sends one read" passes without this, because it does not say an entry is kept.
     Require the case "StrictMode with a usable entry sends no read before the 30 s mark", for a normal open and for a
     reload (where the one-minute look back must be applied exactly once).

2. **The spec promises a read the design does not build.** The `alert-inbox` delta says "The Alerts page SHALL always
   read when it is opened", and D3 says "`/alerts` always reads at once, because its list is fresh and the count beside
   it must agree". D3 only covers a document that is opened on `/alerts`. The monitor is mounted once by the shell with
   deps `[dispatch]`, and `AlertsPage` loads the list, not the status. A user who opens Home with a kept count and then
   clicks the bell gets a fresh list beside a count up to 30 s old, with no status read. "Mark all as read" is hidden
   while that count is 0. Choose one and make design, spec and tests agree:
   - limit the sentence to a page load on `/alerts` (today's behaviour for in-app moves), or
   - also read on an in-app move to `/alerts`, with a task and a test.

3. **One acceptance criterion has no task.** "A run of the nightly browser checks on the branch is green" appears in no
   task or design line. Task 2.4 runs a hand-picked list locally, and this branch's name selects no browser tests in
   CI. Add a task that names the run (`e2e-slow.yml` has `workflow_dispatch`), who starts it, at which point (after the
   push and the merge of main, before the PR is merged), and where its result is recorded.

### Non-blocking notes

- D3, own actions: "when the unread count in the store changes for another reason" must not treat the store's initial 0
  at mount, or the reset to 0 at sign-out, as such a change. Either would write 0 into the kept entry. Writing from the
  three fulfilled actions is safer than watching the value.
- The monitor test's store has no `auth` slice, so reading the user id there throws. Extend the `mount()` helper; do not
  make production code tolerate a missing slice. Clear `localStorage` between cases, or "existing cases stay as they
  are" fails through leaked entries.
- D5 changes what a user sees after a reload: an alert near the reload can be announced up to 30 s later, and the
  "Reload" scenario is edited for it. The ticket's must-not names the message, its 10 s and the 30 s check, which all
  stay, so I do not block on it. Say it plainly in the PR and to the owner.
- "Where the rail fits at its normal spacing, its layout SHALL NOT change" is not true at exactly 460 (508), where the
  compact step already applies. The scenario says "taller than". Align the sentence.
- Task 2.2's count should state the time span of the run: a slow run passes the 60 s window and hides an excess.
