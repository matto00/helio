## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: e86a25682d772c56a2dc66abb89466a4c8104b39. The base was resolved live (`resolve-review-base.sh`, exit 0) as fcdb0228a60a2eb445d250dfe639d58ee019efb6.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed READY, and the branch is task/folder-move-error-e2e/hel-2108.
- **Scope is test-only:** `git diff BASE...HEAD` touches only `e2e/hel2108-folder-move-error.spec.ts` (258 lines) and files in the change dir. The diff on `frontend`, `backend` and `schemas` is 0 lines. No real defect was found, so there is no product fix.
- **What the code designs:** I read `FolderedTableBodies.tsx` and `useResourceFolders.ts`.
  - The item error row is a `tr.folder-table__extra-row` rendered right after the item's own row when `actionError.itemId === item.id` (line 83). The message is in a sticky `folder-table__pin` that is `100cqi` wide.
  - `startMove` calls `clearActionError()` (line 59).
  - `moveResourceToFolder` restores the previous assignment when the PUT fails.
  - There is no Retry or dismiss button. So "dismiss" (reopen Move to, which clears the error) and "retry" (pick again) are the right reading of "as designed", as the spec header states.
- **AC1 (error row on the right item and readable, at 1280 and 390 px):** the spec covers 3 kinds x 2 widths.
  - A `page.route` returns 500 on that one item's `PUT .../folder` only; the backend is never broken.
  - Right item: `following-sibling::tr[1]` of the moved item's own row has the extra-row class and holds the message, and `main` has exactly one extra row.
  - Readable: `toBeVisible`, `toBeInViewport`, and geometry inside both the `overflow-x:auto` scroller and the viewport. At 390 px this is checked at scrollLeft 0 and at the right end, and `scrollLeft > 0` is asserted so the right-end check cannot pass without a scroll.
- **AC2 (item stays put; retry and dismiss):**
  - The item stays put: the item is in Raw and not in Finance after the failure.
  - Dismiss: reopening clears the row, Cancel leaves no extra row, and `hits === 1` proves nothing was sent.
  - Retry: after `unroute`, the PUT is 2xx, the item is in Finance, and it is still there after `page.reload()`. That proves the change was saved on the server, not just optimistic.
- **The green run, re-run by me:** full spec, lane DB and lane ports exported in the same command, 2 workers: **6 passed (31.8s)**, and the 6 throwaway users were deleted. My first attempt had DEV_PORT unset and failed with ECONNREFUSED on :5173. That was my own measurement error, not the work's; the re-run with the lane ports passed.
- **M4, my own mutation (not in the evidence):** I dropped `folder-table__pin` from the item error row (line 86), so the message scrolls sideways with the table. The real readability failure HEL-2078 fixed.
  - Result: **3 failed / 3 passed**. All three 390 px tests fail at spec:140, "scrollLeft 0 right inside the scroller", with right edge 793, 856 and 892 against a 366.5 scroller edge.
  - The 1280 px tests pass, which is correct: the table does not scroll at that width.
  - So the readability geometry is not vacuous. Reverted.
- **M5, my own mutation:** I replaced `clearActionError()` in `startMove` (line 59) with a no-op. Result: **6 failed**, each at spec:232 (`message toHaveCount(0)` after reopening Move to). The dismiss check is real. Reverted.
- **Product code ends with no diff:** after reverting, `git status --short` and `git diff --stat` are both empty.
- **Red evidence is adequate:**
  - The committed M1 and M2 `.txt` files are condensed and were recorded against the cycle-1 spec.
  - The cycle-2 delta only removed an unexercised neighbour assertion and the timeout. The evaluator re-ran M1 and M2 on the current spec (6 failed each, failing assertions named in evaluation-2.md).
  - M4 and M5 above add independent proof that the spec's own assertions turn red.
  - Together this meets the third AC (a mutation that hides the row turns the test red) and the driver's wrong-item mutation.
- **Visual check:** I looked at two screenshots from my runs. In both, the error text sits directly under the moved item, in the shared `InlineError` red, inset to line up with the row content. At 390 px it stays inside the visible scroller at the right end. Nothing overlaps or is clipped.
  - /home/matt/Development/helio/.concertino/runs/HEL-2108/evidence/e2e-evidence/HEL-2108/move-error-sources-390.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2108/evidence/e2e-evidence/HEL-2108/move-error-connectors-1280.png
  - No UI code changed, so a DESIGN.md and light/dark review does not apply.
- **Servers:** stopped with `stop-servers.sh` (STOPPED ports=7540,10447).

### Verdict: CONFIRM

### Non-blocking notes
- M1 and M2 in `evidence/` are still hand-condensed and were recorded on the cycle-1 spec. Fresh re-runs are recorded in evaluation-2.md and in this report. Optionally, re-record them raw on the final spec before archiving.
- The "below the folder header" check is labelled sanity-only in the spec. That label is accurate; the scroller and viewport checks are the load-bearing ones (proved by M4).
