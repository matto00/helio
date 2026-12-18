## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `d9470166be95895810336b0b487b8fbeae3dac51`. That is the evaluation-5 commit, which adds only `evaluation-5.md`
on top of `4a0e85ea0` (the PR head CI ran on). The base was resolved live after `git fetch` with `resolve-review-base.sh` as
`1a3b2c4459c97b7194f62723ac355a70f4694ac4`, which is `origin/main` (HEL-492). origin/main has not moved past the merge.

This is the owner-extended round (escalation `HEL-2185-1797586272515-bec096`, answer `extend-final-gate`). As instructed, I
did not re-open the ruling. I checked that it is recorded truthfully and that nothing else changed.

### What I verified (with evidence)

**Only the ruled change happened since round 2.**
- `git diff --stat 612bc4fd2 HEAD` over this branch's 19 frontend/e2e files shows one file changed:
  `e2e/hel2043-open-page.spec.ts`, +3/-1.
- `git show --remerge-diff 234066dea` is empty, so the merge resolved no conflicts. The main commits it brought in (HEL-1717,
  HEL-492) touch no file this branch changes.
- `git diff 234066dea..HEAD` holds the spec edit, the design.md Risks paragraph, tasks.md 3.6, and evidence and report files.
- The spec edit changes one line, :159, from `clientNavigate(page, "/dashboards")` to `"/home"`, and adds a two-line comment.
  Every assertion is unchanged: the staged title is shown after the apply, the assistant's title is absent, and the server
  ends with "Staged by the reader".
- The product code is byte-identical to what round 2 reviewed.

**The ruling is recorded truthfully.**
- The event log (`.concertino/runs/HEL-2185/events.jsonl` lines 69 and 71) shows:
  - `escalation.raised`, recommending extend-final-gate with option (a): keep the behaviour, record it, and repoint the test
    at `/home`;
  - `escalation.answered`, with `answer: extend-final-gate` and `answer_source: human`.
- design.md Risks states the behaviour accurately. The sidebar "Dashboards" link no longer flushes on the spot, because bare
  `/dashboards` renders the same `DashboardRoute`. Nothing is lost: "Unsaved changes" and "Save now" stay, and auto-save,
  Save now or a real leave writes the edit.
- No spec under `openspec/specs` promises that navigating to `/dashboards` flushes. I checked with `git grep` for unmount
  flush and save-on-leave wording: every hit names "the desktop grid's unmount flush", which still exists unchanged.

**The design.md completeness sentence overclaims.**
- design.md says the gate defect "is closed by running every one: list in `e2e-bare-dashboards-spec-list.txt` ...". I
  confirmed three specs reach bare `/dashboards` but are missing from that list:
  - `hel2043-proposal-card-refresh` (`:29` `startAt: "/dashboards"`);
  - `hel2078-desktop-unchanged` (`:19`, `:88`);
  - `hel2078-folder-header-pinned` (`:264`).
- The substance is still true, because:
  - Evaluation-5 ran those three and the opt-in `HELIO_REFRESH_MATRIX` rows. I read the JSON stats myself:
    - run A: 42 expected, 0 unexpected;
    - run B: 41 expected, 0 unexpected, 0 skipped;
    - run C: 29 expected, 0 unexpected.
  - PR CI ran the whole e2e suite green on this head.
- My judgment is in the notes below. It is not merge-blocking, and this report is the correcting record in the same
  archived change dir.

**PR CI on `4a0e85ea0` is fully green, with no reruns.**
- `gh pr checks 1532`: 31 pass and 1 skipping (`label-update-type`).
- That covers `ci-complete`, all 14 e2e legs, 4 backend legs, 3 frontend-jest legs, `frontend`, `e2e-prod-build`,
  `docker-image`, `security` and CodeQL.
- `gh run list` shows CI run 50371586884 on attempt 1.
- In the full run log, `✘` appears 0 times. These all show `✓`:
  - `hel2043-open-page.spec.ts:142`;
  - all hel2185 picks, lifecycle and fast-back tests;
  - every `hel2043-proposal-card-refresh` and `hel2078-folder-header-pinned` test.
- Log: `/home/matt/Development/helio/.concertino/scratch/HEL-2185/skf3-ci-all.log`. It is non-evidence scratch, written
  whole by `gh run view --log`.
- HEAD differs from `4a0e85ea0` only by `evaluation-5.md`.

**Jest:** I ran the suites this PR touches myself: `useRouteFollowsSelection` (and its fastBack suite),
`DashboardRoute.bare`, `DashboardRoute.bare.mount`, `routePatterns` and `resourceNavigation`. Result: 7 suites, 34 tests,
all passed (3 workers, nice 19). Evaluation-5's full `npm test` count is also confirmed by the green frontend-jest legs.

**File length:** the largest changed file is `AppRoutes.tsx` at 186 lines. Nothing is near the ~400-line limit.

**Acceptance criteria, traced against the code and the running app.**
- Setup: servers via `start-servers.sh` on 7617/10524, with the lane DB exported in the same command, and
  `assert-phase.sh servers` passed. I registered a fresh user through the UI and confirmed its row is in `helio_hel2185`.
  I created dashboards Alpha, Beta and Gamma.
- **AC1:**
  - Code: `useRouteFollowsSelection.ts:63-78` pushes `/dashboards/<id>` when the URL was in step with the previous
    selection.
  - 1280x800 list pick Alpha to Beta: `history.length` went up by 1 and the URL became `/dashboards/<Beta>`.
  - 412x915 title sheet pick Alpha to Beta: up by 1, the URL moved, and the title chip and h1 read Beta.
  - 915x412 list pick: up by 1, and the URL moved to Gamma.
- **AC2:** Back after the sheet pick returned to `/dashboards/<Alpha>` with Alpha shown.
- **AC3:** loading `/dashboards/<Gamma>` fresh opened Gamma, with its tab selected and the title "Gamma".
- **AC4:**
  - The enumeration is in proposal.md, and the PR body's selection-site list matches it.
  - For first run, the `hel2185-picker-url-lifecycle` test "first run from the bare drop zone lands on /dashboards/<id>
    carrying the build result" passes in CI.
  - The refine bar is tier-gated, as round 2 established, and the bare branch passes `firstRun = null` exactly as before.
- **AC5:** the red runs are committed (`red-e2e-output.json`, `red-jest-output.txt`), and the e2e at phone and desktop
  passes in CI.

**Earlier behaviours, re-checked live at 1280x800 unless noted.**
- **One entry per pick:** confirmed above.
- **Repeat or double pick:** re-picking the current dashboard added 0 entries. A synchronous double click on Gamma added
  exactly 1.
- **Fast Back:** I picked Alpha and called `history.back()` in the same task. The URL and the shown dashboard agreed (URL
  Beta, title Beta). The next Back landed on Alpha, again with URL and screen agreeing.
- **Unknown deep link:** `/dashboards/11111111-...` stayed on that URL and showed "Dashboard not found"
  (`skf3-1280-unknown.png`). Picking Beta from there replaced the entry (0 added), which matches `replace: !known`.
- **Tab close:** closing the active Gamma tab moved the URL to `/dashboards/<Beta>`.
- **Delete:** covered by the CI lifecycle test "deleting the routed dashboard replaces the URL with its neighbour". I did not
  re-drive it live, because the routed dashboard's actions menu offers no delete.
- **Bare to id:** the sidebar "Dashboards" link on `/dashboards/<Beta>` resolved back to `/dashboards/<Beta>` and added 1
  history entry. That is the documented C3-adjacent behaviour.
- **No grid remount on bare to id:** this depends on `dashboardViewRoutes.tsx` using one element type, and that file is
  unchanged since round 2. My round-2 MutationObserver probe and the `DashboardRoute.bare.mount` jest guard (green above)
  still apply. I did not re-probe, because the code is byte-identical.

**UI and design.** This PR changes no CSS and no component markup.
- The sheet at 412x915 renders the same in dark and light (`skf3-412-sheet-open-dark.png`, `skf3-412-sheet-open-light.png`).
- So does the side list at 915x412 light (`skf3-915-list-picked-light.png`) and 1280x800 dark (`skf3-1280-alpha.png`).
- Current-item highlighting, tokens and spacing match the sibling screens.
- The console shows only two errors: a 401 on `/api/auth/me` before sign-in, and a 403 from my own fetch that lacked the
  CSRF header. Neither comes from the app.

Persisted screenshots:
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf3-1280-alpha.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf3-1280-unknown.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf3-412-sheet-open-dark.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf3-412-sheet-open-light.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/skf3-915-list-picked-light.png`

None of these claims rests on mtime ordering.

**Cleanup:**
- I deleted the test user `8fe30f1d-5067-4f37-97c3-088c9fe44632` by exact id with `buildUserDeleteSql`. Its three
  dashboards cascaded, and 0 `@example.test` users remain in `helio_hel2185`.
- I stopped the servers with `stop-servers.sh`, and both ports are free. I left no watchers running.

### Verdict: CONFIRM

### Non-blocking notes
- **The design.md overclaim does not need a code round.** The sentence "closed by running every one: list in
  `e2e-bare-dashboards-spec-list.txt`" is inaccurate, because the list misses the three specs named above. It is not
  merge-blocking, for three reasons:
  - The claim it supports is actually true: every spec reaching bare `/dashboards` has a green run, via the executor's list,
    evaluation-5 runs B and C, and the full PR CI.
  - The sentence describes evidence, not behaviour or a contract.
  - This report sits in the same archived change dir and records the correction.
  If the orchestrator touches the archive again before squash, point that sentence at evaluation-5 runs B and C and at this
  report.
- **The PR body still doesn't mention the owner-accepted behaviour change.** Before merge, edit the PR body (not the code)
  to say two things. First, the sidebar "Dashboards" link no longer flushes staged edits on the spot, so the edit waits for
  auto-save, Save now or a real leave. Second, clicking it on `/dashboards/<A>` leaves one extra history entry for the same
  dashboard.
- `resourceNavigation.ts:71-72` still builds `/dashboards/${ref.id}` without `encodeURIComponent`, while both hooks encode.
  Ids are UUIDs, so nothing is affected today. This is a MINOR follow-up at most.
- Tooling hygiene: the Playwright MCP writes its snapshot and console `.yml`/`.log` files into the main checkout's
  `.playwright-mcp/`. That directory is gitignored and shared, and I left it alone.
