## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: 5c0dd64cef1304767756546164859180ef0ebf4a, base 37eb84ab50e8be93d94681fea15e845e9ad264a0 (resolved live).

### What I verified (with evidence)

My own browser run on this commit (one billed source, four steps, a throwaway user on the lane database):
`/home/matt/Development/helio/.concertino/runs/HEL-2310/evidence/.concertino/scratch/HEL-2310/skeptic/final/run.log` (1 passed).

**Acceptance criteria**

| Criterion | Result | Evidence |
| --- | --- | --- |
| 667x375, draft and notice: no part of the run buttons behind the navigation | Met | Both pills 259 to 299, navigation starts at 307; 20 of 20 hit points down each pill land on that pill |
| A whole step row or "Read a sample" can be scrolled into view | Met | Every step row is whole at 24 scroll positions and "Read a sample" at 28, measured below the pinned notice |
| One test fails if buttons and navigation overlap again | Met | `red-overlap.txt`: both pills and the step-row check fail on the old code; `green-overlap.txt`: passes in 6.2 s |
| Upright phones look the same | Met | I compared the baseline files from main with the files after the change: all 36 upright and three 844x390 box files are identical; only the 27 sideways files differ. The six Steps screenshots at 320x568 and 390x844 (idle, draft, notice) are byte-identical too |
| Run buttons not rebuilt | Met | The diff changes only comments in `MobilePipelineActions.tsx` and `PipelineMobile.rows.css` |

**Other sizes and states (my run)**

- Without a notice at 667x375 the scroll area is 199px, as the owner was told. With the notice pinned, 153px of it is free for the list.
- 667x331 (browser bar showing) and 768x480 (the edge of the media query): pills clear the navigation and every row can be read whole, with and
  without the notice.
- Pressing "Save & run" while scrolled down: the notice appears pinned at the top of the area (56 to 102), in view.
- Preview and Runs tabs with the notice: same geometry, no sideways overflow at any size.
- No page errors. Two console messages: a 401 from `/api/auth/me` and a 404 from the pipeline's `/schedule`. This change makes no requests.

**Code.** One wrapper `<div>` in `PipelineMobileLayout.tsx`; the rest of that diff is indentation. The new rules sit in one media block, use tokens,
and give one scroller per mode. The guard inventory lists the new scroller. No HEL-2258 file is touched. The spec delta matches what I measured.

**Root cause.** Fixed-height rows leave the list its own 24px padding, so the column overflows by 16px. `measured-before.txt` shows this, and the fix removes it.

**Gates.** Lint, format, test and build were REUSED on this commit; each ends in `exit status: 0`. The script's spot check re-ran the build: PASS.
`check:test-rules`: OK. The browser specs that read this page passed on the main product commit (17 and 21); the one later product rule applies only
inside the sideways media block.

**Design judgment.** I looked at 667x375 and 390x844 in both themes, idle and with the notice, at the top and scrolled. The pinned notice is opaque, keeps
its tint, border and margins, and reads the same in dark and light. The list ends cleanly above the pills. 390x844 looks as it did.
Evidence, in `/home/matt/Development/helio/.concertino/runs/HEL-2310/evidence/.concertino/scratch/HEL-2310/skeptic/final/`:
`notice-667-dark-scrolled.png`, `notice-667-light-scrolled.png`, `notice-390-dark-top.png`.

### Verdict: CONFIRM

### Non-blocking notes

- The owner's approval that the header and tabs scroll away reached me only in my brief; the run's event log has no record of it. Record it before the PR,
  and quote it in the PR description.
- With the notice shown and the page at the top, 667x375 shows header, notice and tabs but none of the list, so the user must scroll to see it. That
  follows from the approved behaviour, and the design records it.
- `evaluation-2.md` and this report are not committed yet.
