## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: c2e6836aedf07c6d380aaff16aeac342fd55c1ac. Base: 0aea45ef668aa084b7871dd80a67625459688085, resolved live with
resolve-review-base.sh; it equals main's tip, so the branch is current with main. The diff touches only
`e2e/hel1863-revoked-creator-output-panel.spec.ts` and change-dir artifacts. No product code changed.

### What I verified (with evidence)

- **AC1: coverage unchanged.** I read the full diff line by line.
  - Seed: every status assertion is unchanged. This covers the 30 s rows poll, the live share rows = 1 check and the revoke
    status. The seed moved into `seed()` and runs in `beforeAll`.
  - Owner (test 1): unchanged. It checks "Access removed", the Delete/rebind line, the heading and the computed cursor
    `default`. It then reloads in light and dark, asserting `data-theme`, re-asserting "Access removed" and taking a
    screenshot in each.
  - Phone (test 2): the Delete panel click, the bisection and the 43.75 floor are unchanged.
  - Viewer (test 3): unchanged. It checks "Access removed", that "Delete the panel" is absent and that the actions button is
    absent.
  - Share (test 4): unchanged. It checks the exact "Unavailable", the absence of the body line and of `/access/i`, the
    1440x900 viewport, light and dark reloads with screenshots, `dataRequests == []` and final rows = 0. The listener is
    still attached before the first goto.
- **AC2: nothing loosened.** The per-test timeout is unchanged (config 30 s, `retries: 0`, `fullyParallel: false`; I checked
  playwright.config). The only new timeout is the `beforeAll` hook slot (45 s). It is justified as follows:
  - The old test spent a 30 s poll bound inside a 30 s test.
  - The measured seed is about 1.2-1.6 s. In my trace, the slowest seed API call was register at 230 ms.
  - The slot only lets the poll's own named failure surface. It does not hide a slow test path.
  - The evaluator's 35 s-sleep probe shows the hook time is not charged to a test.
- **Phone test equivalence.** The old flow ran on the owner page, which was dark from the theme loop: setViewportSize
  390x844, then reload. That is a fresh boot at phone width in dark. The new flow opens a new owner-context page at 390x844,
  sets dark with an init script, then runs goto. That is also a fresh boot at phone width in dark, in the same context and
  session. The asserted property is the 44px hit region of Confirm and Cancel. It does not depend on the theme or on reload
  versus goto. My run printed `hit region=43.75px` for both buttons, the same as before. The two flows prove the same thing.
- **AC3: my own timings.** Saved at
  `/home/matt/Development/helio/.concertino/runs/HEL-2013/evidence/.concertino/scratch/HEL-2013/skeptic/skeptic-final-timings.txt`.
  - Unloaded, 1 run: owner 4.8 s, phone 1.9 s, viewer 1.4 s, share 3.1 s. 4/4 passed.
  - HEL-1850 condition (i), 4 sequential runs, 16/16 passed:

    | Test | Time |
    |---|---|
    | owner | 11.5-13.0 s |
    | phone | 3.6-3.7 s |
    | viewer | 3.9-4.1 s |
    | share | 7.8-8.0 s |

  - Setup: two pinned busy loops on CPUs 0-1, killed by exact PID and confirmed gone. Playwright ran pinned to the same CPUs
    with `--workers=2` and `nice -n 19`.
  - The slowest test took 13.0 s of 30 s. Under the same condition the old single test took 25.0-26.4 s per the executor's
    evidence. The evaluator measured 26.3-26.5 s for the whole file.
  - My machine was a little busier, so my numbers run about 1-2 s higher than the executor's and evaluator's. They are still
    well inside the budget.
  - PR CI timings are task 3.4 (Delivery). They have not been recorded yet.
- **Attribution: page boot, not the product. This is my own probe.** I ran one contended run with `--trace on` and read each
  context's network log.
  - Owner context: 3321 non-API (dev-build module) requests across its 3 boots. The slowest API call was 69 ms.
  - Share context: 3318 asset requests across 3 boots. The share panel-list route took at most 20 ms.
  - Viewer context: 1107 asset requests for 1 boot. The slowest API call was 65 ms.
  - So each boot is about 1100 module requests, and no product route takes more than 70 ms. The "~85% is dev-build page
    boot under CPU load" attribution holds, and the STOP condition is correctly not triggered.
- **Whole-file / shard.** The whole file took 30.5-32.2 s under my contention. That is the same work as before plus a few
  page opens, below the 48 s defaulted shard weight. Sharding is unaffected: the serial describe is one group, and the file
  was already one group under `fullyParallel: false`.
- **Hygiene.**
  - After my runs, `select count(*) from users where email like 'hel1863%'` on helio_hel2013 returned 0.
  - stop-servers.sh returned `STOPPED ports=7445,10352`.
  - Both busy-loop pairs were killed by exact PID.
- **UI judgment.** Not applicable: no `frontend/**` change. The screenshots the spec takes are unchanged evidence.

### Verdict: CONFIRM

### Non-blocking notes
- My first contended attempt ran with no environment set. I chained `export ... && taskset ... &`, so the exports landed in
  the backgrounded subshell, and Playwright ran without DEV_PORT or DATABASE_URL.
  - All three runs failed in `beforeAll` at 0 ms. BASE_URL fell back to port 5173, where nothing was listening (checked with
    `ss`). No users were registered and no rows were written.
  - That attempt also had no DATABASE_URL, so db.cjs could only have resolved the shared dev DB from backend/.env, and only
    for the global teardown. I am disclosing this against C14.
  - With no users recorded, that teardown had nothing to delete by id. My reruns exported the environment in the same shell.
- Optional, as the evaluator suggested: a `toHaveAttribute("data-theme", "dark")` after the phone goto would make the "dark,
  as before" claim self-checking. The old test did not assert it either.
- Test pages are not closed per test. They stay open until `afterAll` closes the contexts, which matches the old single-test
  behaviour. A `page.close()` at the end of each test would cut background polling under contention. This is not needed for
  the budget.
- When recording PR CI timings, report the seed (`beforeAll`) separately from the per-test durations.
