## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: c2e6836aedf07c6d380aaff16aeac342fd55c1ac. Base: 0aea45ef668aa084b7871dd80a67625459688085, resolved live with
resolve-review-base.sh. The change touches tests only: `e2e/hel1863-revoked-creator-output-panel.spec.ts` (233 -> 274 lines)
and the change-dir artifacts.

All of my evidence came from my own runs in the lane worktree. The servers ran on the lane DB `helio_hel2013`. DATABASE_URL was
`jdbc:postgresql://localhost:5432/helio_hel2013?user=$USER` with DB_USER=$USER, exported in the same command as
start-servers.sh and for every Playwright run. db.cjs strips the `jdbc:` prefix, so psql accepts the URL. pg_stat_activity
showed the backend connected to helio_hel2013. I did not open any .env file. Raw outputs are in
`/home/matt/Development/helio/.concertino/scratch/HEL-2013/eval/`.

### Phase 1: Spec Review — PASS
Issues: none.
- AC1 (coverage unchanged): I compared the old test (base lines 47-232) with the new tests one assertion at a time. Results:
  - Seed (base 50-134): moved to `seed()` (new 65-161). Every status assertion, the 30 s poll and the live-rows=1 check are
    unchanged.
  - Owner (base 137-159): moved to test 1 (new 179-197). The four assertions, the computed cursor, the light/dark reloads with
    the `data-theme` and "Access removed" checks, and both screenshots are identical.
  - Phone (base 163-187): moved to test 2 (new 199-230). The click, the bisection and the 43.75 floor are identical.
  - Viewer (base 190-196): moved to test 3 (new 232-238). Identical.
  - Share (base 199-231): moved to test 4 (new 240-273). The listener and its regex, all three assertions, the 1440x900
    viewport after the first goto, the light/dark reloads with screenshots, `dataRequests == []` and the final rows=0 are
    identical.
- AC2: no assertion is loosened or dropped, and the per-test timeout is unchanged (30 s). The only new timeout is the
  beforeAll slot (see Phase 2).
- AC3: local timings are recorded by the executor, and I re-measured them below. The PR CI timings are task 3.4, which is
  correctly left for Delivery.
- AC4: the flake list belongs to the driver (lane brief). No repo edit was needed.
- There is no scope creep and no product code changed. tasks.md matches what was done. workflow-state CONSTRAINTS is `[]`.

### Phase 2: Code Review — PASS
Issues: none.

Gates I ran myself in WORKTREE_PATH:
- `npm run lint` clean.
- Prettier clean on the spec and the change dir.
- `tsc --noEmit -p e2e/tsconfig.json` clean.
- `check-e2e-evidence-paths` and `check-e2e-user-cleanup` clean.
- The spec is 274 lines, under ~400.

The frontend jest and build gates do not apply because no `frontend/**` file changed.

Full spec file, unloaded (nice -n 19, --workers=2), 3 sequential runs, 12 of 12 passed. Per-test times:

| Test | Time |
|---|---|
| owner | 5.2 / 4.3 / 4.3 s |
| phone | 1.9 / 2.0 / 1.9 s |
| viewer | 1.4 / 1.4 / 1.4 s |
| share | 3.1 / 3.1 / 3.2 s |
| whole file | 14.7 / 13.0 / 12.9 s |

Full spec file under HEL-1850 condition (i), 4 sequential runs, 16 of 16 passed. Setup: two
`taskset -c 0,1 nice -n 19 sh -c 'while :; do :; done'` loops (PIDs 1630287 and 1630288, killed by exact PID and confirmed
gone), with Playwright also run under `taskset -c 0,1 nice -n 19 ... --workers=2`. Per-test times:

| Test | Time |
|---|---|
| owner | 11.0 / 10.3 / 10.2 / 10.4 s |
| phone | 2.9 / 3.2 / 2.9 / 3.0 s |
| viewer | 3.1 / 3.5 / 3.5 / 3.6 s |
| share | 6.7 / 6.6 / 6.7 / 6.8 s |
| whole file | 26.3-26.5 s |

The slowest test is 11.0 s of its 30 s budget. These numbers match the executor's evidence. The old single test was
25.0-26.4 s under the same condition.

Mutations, one per test, run in a detached scratch worktree at the reviewed SHA (since removed). Each is my own choice and
differs from the executor's:
- Owner: cursor `default` -> `pointer`. Result: red ("Expected pointer, Received default").
- Phone: floor 43.75 -> 44.25. Result: red (received 43.75). The floor is the exact measured value, so the probe is tight.
- Viewer: page opened in the owner's context instead of the viewer's. Result: red (the `/Delete the panel/` count was 1).
  This shows the test discriminates viewer from owner.
- Share, first attempt: page opened in the owner's context. Result: stayed GREEN. This is expected: the share URL renders the
  public share viewer for any context. It is not a test defect, but it was a weak mutation of mine.
- Share, second attempt: an injected `fetch` of the panel's rows route before the `dataRequests` assertion. Result: red. The
  listener recorded the rows path, so it would catch a real share-view data request.

The beforeAll 45 s slot (point 4) is justified by measurement:
- Measured seed: 1.2-1.6 s.
- The slot is the seed poll's own 30 s bound plus headroom, so a slow pipeline run fails with the poll's named message
  instead of a generic hook timeout. It does not hide a slow test path.
- Probe: I injected a 35 s sleep into beforeAll. The hook completed and the phone test passed, reported at 1.9 s, which shows
  that `test.setTimeout` in beforeAll sets the hook's own slot and that seed time is not charged to a test.

The phone test change (point 5) preserves what the old test proved:
- Old behaviour: the owner page, already dark from the theme loop, was resized to 390x844 and reloaded. That is a fresh boot
  at phone width in dark.
- New behaviour: a new owner-context page at 390x844, with the dark theme set by an init script before the first goto. That
  is a fresh boot at phone width in dark, with one boot instead of a reload.
- Probe: I added `data-theme == dark` and "Access removed" assertions after the goto, and both passed. The phone state really
  boots dark on the revoked panel.
- Every assertion the old phone block made is kept. The probe asserts are not in the committed test, and neither were they
  in the old one.

DRY, readability, type safety and error handling are fine. The extracted `seed()` and `Fixture` interface are small and typed.
The editor context closes after the revoke and the other contexts close in afterAll. My runs left no user residue in
helio_hel2013: 0 `hel1863%` users after teardown.

### Phase 3: UI Review — N/A
None of the Phase 3 trigger paths changed (frontend/**, ApiRoutes.scala, schemas/**, openspec/specs/**). The change is
test-only, and the e2e runs above drove the UI flows themselves.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The executor's evidence says the phone test boots "dark ... as the old flow had set dark". The test never asserts the
  theme, which matches the old test, so this is fine. If dark is part of the intended evidence, a one-line
  `toHaveAttribute("data-theme", "dark")` after the goto would make it self-checking. My probe shows it passes.
- The beforeAll time is not part of any test's reported duration. When you record PR CI timings (task 3.4), note the seed
  separately so the per-test numbers are not read as covering the whole file.

Cleanup: stop-servers.sh reported ports 7445 and 10352 stopped and free. Both busy loops were killed by exact PID and
confirmed gone. The mutation worktree was removed with `git worktree remove`.
