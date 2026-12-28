## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md): HEL-2302 and HEL-2308 together

Reviewed: f39a85a620782507e5708b529f11baf2fff616ef (last code commit fc632e992) against origin/main cc598434d.
Earlier reports still stand for each ticket alone: evaluation-1.md and evaluation-2.md here, and evaluation-1.md in
`phone-run-pills-in-layout`. This report covers the combination and the changes since.

### Phase 1: Spec Review — PASS
- HEL-2302: coverage, saving and unchanged results still hold on the merged code. The CI figure is still owed at delivery.
- HEL-2308: all three criteria still hold. After its own evaluation the product code of the phone page did not change:
  the merge brought no non-test change under `frontend/src`, and fc632e992 changes comments and one test title.
- fc632e992 also fixes the wording notes from both earlier reports.

### Phase 2: Code Review — PASS

**Records read.** The hook log of fc632e992 is green: 1,440 root and 14,223 frontend tests, no type error. The two browser
records on the same code: 7 passed and 3 skipped, then 31 passed. The three skips are the 390 and 768 sweeps, which this
branch does not change. The commit after that code touches two `changed-files.md` files only.

**Do the two HEL-2308 tests still catch the fault after HEL-2299's rewrite? Yes.** I changed the running app's stylesheet,
ran the tests, and restored it.

| Test | Bar over the list, end of scroll cleared (the old layout) | Bar over the list, nothing cleared | Restored |
| --- | --- | --- | --- |
| `hel2288-billed-samples-on-request`, 390 test | red: 114 and 12 overlaps | red: 106 and 12 | passed |
| `hel1582` fit-and-sheet, AC3 clearance | passed, as expected: it looks at the end only | red: 731.8 against a limit of 684 | passed |
| `hel1631`, 375px draft test | passed | **passed** | passed |

Each red is the assertion that names the fault. So the `hel2288` check alone holds the ticket's fault, and AC3 holds the
end of the scroll with a taller bar.

**`hel1631` does not hold the clearance.** HEL-2308's evaluation-1.md says it does. Its list is too short to reach the bar,
so its "list still clears the action bar" line cannot fail this way. No cover is lost, because AC3 fills the draft slot
and goes red. The pull request text should name AC3 only.

**Merged TypeScript under the new checks.** I planted one type error in each of three files that main or HEL-2308 brought or
changed: `frontend/src/theme/themeSizeParity.css.test.ts` (new on main), `e2e/support/hel1583-glass-nav/icon.ts` and
`helio-mcp/src/tools/read.ts`. Each was refused by its own check. On the restored tree all three checks exit 0 and the
guard passes (8 of 8), with main's changed `ci.yml`.

**Other browser tests on this code.** I ran three files that touch the run controls or the phone page and were not in the two
records: `hel1096-run-to-update-affordance`, `hel1668-phone-sheet` and `hel2269-run-while-stream-opens`. 20 passed.

Evidence:
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/eval3/eval3-mut-old-layout.txt
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/eval3/eval3-mut-absolute.txt
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/eval3/eval3-clean.txt

### Phase 3: UI Review — PASS
I looked at two fresh images from my runs, both dark at 375x812: the list scrolled to its end, and the draft state (taken
while the sheet was still fading). The last item ends above the pills, the pills end above the nav, and the draft chip
sits above them. I did not repeat the light theme, 667x375 or the viewer state: the page code is the one the earlier
report measured.

**Open questions to the owner, not approved here:**
1. The list no longer shows beside the run buttons.
2. At 667x375 with a draft and the "This pipeline changed" notice, 24px of the list are left and the buttons are partly
   behind the nav.

I found nothing that makes either worse than stated, but I did not measure the second one again.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- In the pull request text, name `hel1582` AC3 as the test that replaces the removed "publishes the bar's measured
  height" Jest check, and leave `hel1631` out.
- `openspec/specs/pipeline-detail-mobile-layout/spec.md` lines 4, 47 and 240 and `pipeline-detail-spine-layout/spec.md`
  line 45 still say "floating", and line 4 also says "measured clearance". Correct them at archive.
