## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: d999409c128ac38fab72a7ea1c5fbce8a902cfe7. Review base resolved live by `resolve-review-base.sh`:
4f6e98b312a8ecfc7d91b72570c7c8554dda783c. Commits: 7c25f30ee (red), 3f47ead6d (`.hot` z-index), d999409c1 (recapture).

Verdict: ESCALATION
Question: Should the landing captures show the news board with HEL-2028's default same-title grouping turned off by the
pipeline (`localStorage["helio.storyPanels"]="off"`), when no user can reach that state through the UI?
Options: keep-opt-out-and-record-it, retitle-one-news-replica-panel-so-the-default-app-renders-4-panels, capture-the-default-story-block-with-per-case-rects, free-form
Context: See "Escalation" under Phase 1. The executor decided this alone during implementation; it is not in design.md
or the design gate's record, and the ticket exists so the landing page "doesn't promise a UI the app no longer has".
The evaluator cannot settle it without guessing at the owner's product call.

### Phase 1: Spec Review — FAIL (one escalation, two artifact findings)

- AC1 (v3 shell, both themes, pipeline only, no hand edits): met for the shell. I viewed uc-news-light,
  uc-helio-dark, uc-fantasy-light and og.jpg: each shows the rail, a 200px context list and the six-tab bar. The
  pre-v3 capture (main's uc-news-light) shows the old sidebar and breadcrumb, for comparison. No hand edits found:
  - Content evidence: capture-run.txt logs the same four rectangles for all twelve captures, and they equal the
    committed `rects.json` byte for byte. The pixel check passes on the committed JPEGs and fails 12/12 on main's
    pre-v3 `rects.json` (see Phase 2), so the committed images are v3 captures that match the run's DOM measurement.
  - Temporal evidence (mtime, so weaker; I did not relocate any files): the twelve JPEG mtimes are 17:22:55 to
    17:27:42, about 26 s apart, in the same order as the log (launch, revenue, oss, fantasy, news, helio; light then
    dark). rects.json and og.jpg are 17:27:42, capture-run.txt is 17:27:42.7, and d999409c1 was committed at 17:38:18.
    The worktree is clean, so the committed bytes equal the files on disk.
- AC2 (rects match every capture, by a check that can fail): met. See Phase 2 for my own mutations.
- AC3 (OG from a v3 capture): met. og.jpg is 1200x630, cut from uc-launch-light by the same code path.
- Driver additions: the byte delta of +31958 is correct. I measured it with `git cat-file -s` over the 12 shots plus
  og.jpg: 2547240 on base, 2579198 on HEAD. D7's post-capture surfaces are recorded in byte-delta.md. The seed data was
  not extended.
- Constraint C1 is honoured: `hel1591-landing-rects.spec.ts` reads the committed JPEGs from disk and compares
  `rects.json` with their pixels. C2 is honoured: the hotspot guard uses Playwright's hit-tested `click()` plus
  `elementFromPoint`, and the red run against the unfixed CSS is committed.
- **Escalation, the news board's story grouping.** `scripts/landing-captures/lib/shell.mjs:38` sets
  `localStorage "helio.storyPanels" = "off"` in every capture context. `frontend/src/features/panels/ui/grid/story/storyPrefs.ts:11-18`
  says automatic same-title grouping is ON by default on every surface, and that the opt-out is a localStorage-only
  POC flag. `git grep` finds no UI that writes it. So the default app, given the same dashboard, draws the photo and
  summary ("Meta AI Models" twice) as one story block, and the committed news captures show a state a real user
  cannot reach. That conflicts with the ticket's purpose and with D7 ("Whatever renders is what ships; nothing is
  hidden to make a capture prettier"). It is unlike D7a, where a verified user really never sees the banner. The
  executor's reason is real: grouped, the board measures 3 items and breaks the shared four-rectangle layout. But
  choosing between the options above is a product-look call, and no design gate or driver ruling records it.
- **Planning artifacts do not match the implementation.**
  - design.md D5 still specifies a 32x32 gutter block and "the union bounding box of the four rectangles, grown by 8
    CSS px". The code (`e2e/support/hel1591LandingInk.ts:24`, `:75`) uses a fixed board region [240,100,1440,668]
    and a 16x16 gutter block.
  - The story-panels opt-out appears in no design decision.
  - proposal.md "Impact" still says "No product UI change", while its own What Changes and D7b add the `.hot` fix.
- Tasks: every task is checked and matches the diff. Task 2.12 (cases.ts unchanged) is correct: the panel order is
  the same.
- Scope: one product change (`.hot` z-index), covered by the driver's fold-in ruling (D7b). No other drift.

### Phase 2: Code Review — PASS (with findings carried into the change requests)

Gates, run fresh in WORKTREE_PATH:
- `npm run lint`: exit 1. All 24 errors are in `scripts/concertino/**/*.cjs`, which is gitignored (`git check-ignore`
  confirms it). This is the known CON-313 issue and the PR adds none. `npx eslint --max-warnings=0` on the six
  changed source files exits 0.
- `npm run format:check`: 0. `npm run typecheck`: 0. `npm --prefix frontend run build`: 0.
- I ran every other pre-commit hook step one by one (check:repo-integrity, e2e-types, helio-mcp-types, schemas,
  spec-structure, openspec and its selftest, scala-quality, the e2e-* checks, no-credential-leak, tokens, and 26
  more). All exit 0.
- `npm test`: root suite 134/134. Frontend: 1 suite failed, `sessionResetGuard.test.ts` (8 tests), with EACCES on
  `frontend/src/shared/.hel993-bfs-unreadable.ts`. That file is a temporary fixture that
  `check:no-credential-leak:selftest` creates, and I was running that selftest in parallel with jest. The file no
  longer exists, and rerunning the suite gives 8/8. My own concurrent runs caused this; it does not come from the
  diff. (Follow-up candidate, MINOR: the selftest writes an unreadable file into `frontend/src`, so any jest run
  next to it fails.)
- Skipped hooks (CON-185): all three commits used `-n`, and the executor disclosed it with the CON-313 reason. The
  hook steps the executor skipped (schema drift, OpenSpec hygiene, full jest) pass in my run above. That covers the
  content.

Is the pixel check proof, and can it fail? Yes, within documented limits. The orchestrator asked about three
deviations:
- T = 75 is not a loosening. It is D5's own formula, max(24, 3 x 25), using the measured 99.9th percentile of 25.
- The fixed scan region is arguably stronger than D5's version: a wrong `rects.json` cannot move the region it is
  judged in.
- The 16x16 gutter is a smaller median sample. It is fine on a `plain` canvas.

My independent mutations, run through `HEL1591_RECTS_FILE`:

| `rects.json` given to the check   | Result               | Assertion that fired |
| --------------------------------- | -------------------- | -------------------- |
| main's pre-v3 file                | **12/12 fail**       | assertion 4          |
| rect 2 moved up 30                | 12/12 fail           | assertion 4          |
| rect 3 moved down 30              | 12/12 fail           | assertion 4          |
| rect 1 moved left 30              | **1/12 fail** only   |                      |
| rect 2 moved right 15             | 0/12 fail (passes)   |                      |
| rect 4 grown 40 on every side     | 0/12 fail (passes)   |                      |

The grown case is the documented limit (spec header; the 1px DOM measurement in `writeRects` guards it). The check is
weak on leftward and small horizontal offsets: a left shift is only caught where a panel has ink near its right edge.
That is not blocking. D4's DOM measurement of each captured page is the primary proof, and every rectangle the spec
scenario requires is caught. Persisted outputs:
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval1/m-old.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval1/m-left30.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval1/m-right15.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval1/m-grow40.txt

Code quality:
- File sizes are within budget (`shell.mjs` 160, `hel1591LandingInk.ts` 165, `capture.mjs` about 115).
- Comments carry their reasons, as CONTRIBUTING's ticket-reference rule requires.
- There are no `any` escape hatches.
- `assertDashboard` is stricter than the old check, which accepted a name anywhere on the page.
- `writeRects` checks all twelve counts before comparing.
- Error messages name the case and theme.

Two minor code-level findings, not blocking:
- `dismissBanner` swallows the `waitFor` timeout and then re-asserts. That is fine, because the re-assertion throws.
- `primeTabs` breaks out after 8 attempts without failing until the final strip comparison. That is acceptable.

### Phase 3: UI Review — PASS (objective checks)

- Servers were started with start-servers.sh on helio_hel1591 (DATABASE_URL exported in the same command), and
  stopped with stop-servers.sh (`STOPPED ports=7023,9930`).
- `e2e/hel1562-landing-page.spec.ts`, `hel1591-landing-rects.spec.ts` and `hel1591-landing-hotspots.spec.ts`: 54/54
  pass, 2 workers.
- Live checks on http://localhost:7023/:
  - At 1440, 1100, 768 and 375, all four `.hot` buttons win `elementFromPoint` at their centre, and there is no
    horizontal scroll.
  - A real click on hotspot 2 sets `[expanded]` and opens the hint status.
  - Tab plus Enter moves to hotspot 3 and opens it (focus outline `solid`). Every hotspot has an accessible name
    ("Launch week panel N: show a follow-up prompt").
  - Console: 0 errors, 0 warnings.
- At 1100 the outlines sit on the new captures' panels. Screenshot:
  /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval1/landing-1100.png
- Observed in the captures and carried as change request 3:
  - All 12 captures and og.jpg show the hover-only panel controls (refresh, expand, more) on the top-right panel,
    although the pointer is parked at (1430, 700) bottom right. It has not been root-caused. Hypothesis, unverified:
    the banner's Dismiss click lands in that area just before the shot.
  - The orange dot on the active dashboard in the context list is the app's existing active marker. The pre-v3
    capture had it too. Not a finding.

### Overall: ESCALATION

The code, gates and evidence are sound. The verdict depends on the product call above. Cycle 2 needs the ruling and
the change requests below.

### Change Requests
1. Apply the ruling on the story-panels question. If the opt-out stays, add a design decision (say D7c) that records
   it, its reason (grouped, the board measures 3 items) and the ruling's source. Update README line "HEL-2028" to
   match. If the ruling is a retitle or per-case rects, implement that and drop `shell.mjs:35-38`.
2. Bring design.md D5 in line with the code: the fixed board region [240,100,1440,668] and why it is fixed; the 16x16
   gutter; T = 75 from the formula. Add the known blind spots: an over-large rectangle (already stated in the spec
   header) and leftward or under-30px horizontal offsets. Fix proposal.md "Impact": "No product UI change" becomes
   "one product CSS change: `.hot` z-index (D7b)".
3. Root-cause the hover controls shown on the top-right panel in every capture (`lib/shell.mjs` `dismissBanner` and
   `capture.mjs:54-56`). Then either make the capture reach a resting state through a real pointer move, which the
   pipeline already does, or record why the controls are part of the resting state. Never hide them with CSS.

### Non-blocking Suggestions
- `hel1591LandingInk.ts`: an outer-ring check, or a per-rectangle left/right content-edge check, would catch the
  left-shift and 15px cases. Optional, because D4's DOM measurement already guards them.
- og.jpg is a centre crop that cuts through the rail icons and the search chip. It is unchanged behaviour (D6), but
  worth a look by the skeptic.
- Follow-up candidate (MINOR): `check:no-credential-leak:selftest` writes an unreadable temporary file into
  `frontend/src/shared`, which breaks a concurrent jest run of `sessionResetGuard.test.ts`.
