## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `43eeffad616773b72443375a9b36335fbb29699f` (red `0895711bd`, fix `43eeffad6`) against live base
`58394794ff65c94e9f27d1a00b2aa4add5a346f5` (origin/main, resolved by `resolve-review-base.sh`).

### Phase 1: Spec Review — FAIL

The product change matches the owner ruling (`rescope-js-scrollintoview`, events.jsonl line 16): `IdText` calls
`scrollIntoView?.({ block: "nearest", inline: "nearest" })` on focus, the id has `scroll-margin: var(--space-2)`, the
shared ring token and offset are unchanged, and desktop layout does not move. The spec delta covers every focusable id.
The ACs are met in the running app (see Phase 3). The evidence does not meet the ruling's terms:

1. **Red evidence is not the raw runner output (owner rule 2026-12-14 and the ticket's owner ruling: "committed
   before the fix with the raw runner output").** `evidence/red-run.txt` says so itself: blank lines dropped, code
   frames and trace lines dropped, and the dark half condensed (no throwaway-user lines for tests 2-5, no Tab path
   for the long id, a one-line hand-made summary, a hand-written verdict line "2 failed (...), 3 passed").
2. **The red run was not taken on the committed red spec.** red-run.txt places the tests at lines
   `176 / 190 / 202 / 226 / 264`. In the spec committed in `0895711bd` they are at `184 / 198 / 210 / 236 / 277`
   (`git show 0895711bd:e2e/hel2125-audit-id-focus-ring.spec.ts | grep -n '^test('`). So the file was edited after the
   recorded run. Nothing proves the committed guard was ever red.
3. **Task 2.3 is ticked `[x]` but its double-click hand check was not run** (green-and-mutation-runs.txt, "NOT DONE").
   The design calls the check non-blocking. I ran it (Phase 3: it works), but tasks.md and the evidence must not
   claim it was done when it was not.
4. **The vertical walk deviates from design Decision 3 for a reason that is not true.** Decision 3 requires the
   Shift+Tab walk to assert "the ring's top ... (plus the other three edges)". The spec asserts top and bottom only,
   and its comment (e2e/hel2125-audit-id-focus-ring.spec.ts:258-259) says "a 36-character id in column 2 is wider than
   the 390 px box". That is false. A 36-character id is 216 px wide (HEL-2100 log: `"box":216`) and the box's client
   width is 340 px. My all-edge walk on the fix (both themes) has every id's left and right edges inside (minimum
   right margin 4.12 px). after-measurement.txt also says the fillers were "+38.9 px outside on the right before".
   That is a real horizontal clip on base code that the walk could catch, and it does not.

Other items: all non-retired CONSTRAINTS C1-C9 are honored in the diff (red commit before fix, spec 324 lines, no
file past ~400, scratch outside the tree). No scope creep. No API or schema impact.

### Phase 2: Code Review — FAIL

Gates, run fresh by me in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: clean (zero warnings).
- `npm run format:check`: "All matched files use Prettier code style!"
- `npm run typecheck`: clean.
- `npm test`: root 134 suites / 1377 tests passed. Frontend 1215 suites / 12314 tests / 20 snapshots passed.
- `npm --prefix frontend run build`: succeeded.
- No backend files changed, so `sbt testFull` does not apply.

Code: the handler is minimal and typed, and its comment is accurate. The optional call follows the existing jsdom
idiom. The CSS uses tokens for its spacing (`1px` is within the "≤ 4px may be literal" allowance, DESIGN.md §3
[mechanical]). The unit tests pin the call and the no-`scrollIntoView` path. No dead code, no TODOs, no `any`.

Issue (guard correctness):
5. **The 1280 px "scroll unchanged" assertion checks the wrong value.** e2e/hel2125-audit-id-focus-ring.spec.ts:317-323
   asserts `hit.before` equals `{left: 0, top: 0}`. `hit.before` is the box's scroll offset read before the final Tab
   (`tabTo`, lines 89-94), so the assertion can never see the effect of the Tab onto the id. Its message, "a Tab onto
   a wholly visible id at 1280 px leaves the scroll position as it was", is not what it checks. The behavior itself
   is correct: my probe after the Tab measured `scroll [0,0]` in both themes. But this is a passing check that proves
   nothing about what its message claims.

### Phase 3: UI Review — PASS (behavior); the guard and evidence issues are listed above

Servers: `start-servers.sh` on 7557/10464 with the lane DB `helio_hel2125` exported in the same command, then
`assert-phase.sh servers` printed PASS. All Playwright runs used the lane DB, 1-2 workers, one batch at a time.
- `e2e/hel2125-audit-id-focus-ring.spec.ts` on the fix, light and dark: 5/5 passed each time.
  - Actor token id: `scrollLeft 200`, right clip −3.70 px. Long id: unchanged at `scrollLeft 115`.
  - Visible id: scroll position `{100,0}` before and after focus.
  - Shift+Tab walk: no violations.
- Regression run, light, 2 workers: 31/31 passed. It covered `hel2075-audit-table-stable-widths`,
  `focus-presence-guard`, both `state-surface-contrast-guard-*` specs and hel2125.
- Dark run of `hel2075` and `hel2125`: 7/7 passed.
- I also ran my own scratch probe (outside the repo tree, not committed), in both themes, numbers identical:
  - **390 px all-edge walk** (scrolled to the bottom, then Shift+Tab up through every id): every id's ring is inside
    the scroll box on all four edges. Minimum margins: right 4.12 px, top 2 px (step 14), bottom 5 px (step 1).
  - **Header geometry:** sticky header height 31 px, computed `scroll-padding-top` 35 px. The `th` has
    `line-height: normal`, `font-size` 10 px and a 14 px button. So the 1.4 factor matches today's mono-font metrics.
  - **Actor token id at 1100 and 768 px:** reached by Tab, ring inside (right margins 329.9 / 181.7 px), no scroll.
  - **1280 px, after the Tab onto the long id:** box scroll `[0,0]`, ring inside. desktop-before.txt and
    desktop-after.txt match on every number, and my run reproduces them.
  - **Pointer focus plus double-click (task 2.3's hand check):** at 390 px with `scrollLeft` 115, I clicked the token
    id's visible slice. `scrollLeft` went from 115 to 200 and the token took focus. A double-click then selected
    `7730022f` (the id's first hyphen-delimited word). Text selection still works after a pointer-focus scroll.
- No console errors appeared in any test that ran. Keyboard reachability and `:focus-visible` hold for every id
  (`fv: true` at every step).
- I did not reproduce the red myself. That needs a second server pair serving unfixed code, and the only way to get
  one here is `start-servers.sh` on a scratch worktree, which copies env files into it (constraint C1). Change
  request 1 has the executor produce it.

### Overall: FAIL

### Change Requests
1. **Replace the red evidence with raw runner output from the committed red spec.**
   - Run the spec exactly as committed in `0895711bd` against unfixed code. Do this in a detached scratch worktree at
     `0895711bd`, or by temporarily reverting only the three `frontend/src/features/audit/ui/AuditEventTable.*`
     changes and restoring them afterwards. Run it in light and dark, using the same command form as before
     (`--reporter=list`).
   - Save each run's stdout byte-for-byte with the Write tool: nothing dropped, trimmed or summarised (owner rule
     2026-12-14). Any header text goes in a separate file or a clearly fenced preamble, not inside the output.
   - The test line numbers in the output must match the committed spec (`184/198/210/236/277`).
   - Put the raw output in the commit that precedes the fix commit, rewriting the branch's two commits if needed,
     so the red is still committed before the fix.
2. **Make the Shift+Tab walk assert all four edges, as design Decision 3 requires.** In
   e2e/hel2125-audit-id-focus-ring.spec.ts:258-267, loop over `["left", "right", "top", "bottom"]` and delete the false
   "wider than the 390 px box" comment. My walk shows all four edges pass on the fix. Include this test's base-code
   result in the raw red output from CR1. after-measurement.txt's "+38.9 px" claim implies it will also be red on the
   right edge.
3. **Fix the 1280 px scroll assertion.** At e2e/hel2125-audit-id-focus-ring.spec.ts:317-323, compare the scroll offset
   after the Tab (`assertRingInside`'s returned `m.scroll`) with `hit.before`. Keep the `{0,0}` expectation if you like.
   Then show the assertion can fail: for example, a scratch mutation that sets `scroll-margin` large enough to force a
   scroll at 1280 px, quoted and reverted in green-and-mutation-runs.txt.
4. **Make tasks.md and the evidence truthful about task 2.3.** Either run the double-click hand check yourself and
   record it, or cite this report's measurement (scrollLeft 115 → 200, then selection `7730022f`) in
   green-and-mutation-runs.txt. Do not leave the task ticked while the evidence says "NOT DONE".

### Non-blocking Suggestions
- `scroll-padding-top`'s `var(--eyebrow-size) * 1.4` depends on the mono font's `line-height: normal` metrics. A
  change of mono face would silently change the header height. The walk guard would catch that (mutation (d)), so
  this is acceptable. The comment could add that the guard is what keeps the value honest.
- The DESIGN.md sentence says the `scroll-padding-top` is "the height of the sticky header", but the value is the
  header plus the ring's 4 px reach. Adding "plus the ring's reach" would make it match. design.md Decision 2 says
  "equal to the header's height" too; the evidence explains the extra 4 px, but the artifact still says otherwise.
- The "already wholly visible" test focuses with `.focus()`, not a keyboard Tab. That is fine for the handler, but the
  spec scenario says "a keyboard user".
