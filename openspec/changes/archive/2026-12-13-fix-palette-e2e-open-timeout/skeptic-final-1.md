## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD acbc78ec5783be98846d99e9addd459724847517 (merge of origin/main into f0f82447c). The base was resolved live
with resolve-review-base.sh (rc 0): bd51630fc (HEL-2049). Lane DB helio_hel2118 was used for the servers and for every
Playwright run (`DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2118?user=$USER DB_USER=$USER` in the same
command). That form satisfies HEL-2049's `dbConnection` (it reads `E2E_DATABASE_URL || DATABASE_URL`, strips `jdbc:`
and takes `DB_USER`). Ports were 7550/10457, there were 2 Playwright workers and everything ran under `nice -n 19`.

### What I verified (with evidence)

- **Diff scope.** `git diff bd51630fc...HEAD` contains one code file,
  `e2e/hel2094-shared-pipelines-palette-recents.spec.ts` (+17/-3), plus the change artifacts. The merge (f0f82447c..acbc78ec5)
  did not touch this spec or its helpers. It brought HEL-2049's db.cjs guard and one package.json script line, and no
  dependency changes.
- **Red before the fix (C2).** 45962f66c contains root-cause.md and the unfixed red `.txt` and no spec change. The spec
  change is in f0f82447c.
- **Assertions preserved.** I compared the spec against bd51630fc. Every grantee-test assertion is unchanged, including
  the private-pipe seed and `/private/i` toHaveCount(0). The owner tail (goto `/`, openPalette, fill "palette private",
  visible, not "Shared") moved verbatim into the new test :156, which seeds the same private pipeline. The original
  assertion only checked the never-shared private row, so the lost context (grants, then revokes) was never under test.
  The change adds no timeout, retry or `test.slow()`. The grantee test's owner `page` never navigates, and its
  `page.request` shares the context cookie jar. `registerUser` keeps the HEL-1301 cleanup record. So the switch from
  `registerAndLogin` plus `isolate` loses nothing that test used. The reason the owner-row test keeps the UI login
  (it needs the signed-in hint for `/`) matches auth.ts.
- **H0 is the root cause (independent of the reports).** I parsed the four attempt-1 CI traces
  (scratch `ci/r<run>/a<artifact>`, the ids match ci-trace-analysis.txt) with my own parser (`sk-gotos.cjs`). Spans
  were 30.6-31.2 s. Document loads were 1.6-3.5 s each: /login 2.8-3.3, /pipelines 2.4-3.3, / 2.0-3.5. In two traces
  the owner's final `goto("/")` had not even been recorded as finished. There is no sign of a palette defect: the
  budget simply runs out at the tail. root-cause.md's per-hypothesis table and design Decision 1's pre-set rules agree
  with this.
- **Load calibrated by page-load time, not by loop count.** I ran both versions under 10 niced busy loops (PIDs
  659261..659305, stopped by exact PID, none remain) on top of ambient load (load average 20-24 from other lanes).
  - UNFIXED (detached scratch worktree at 45962f66c, same servers), `-g "a viewer and an editor" --repeat-each=4 --trace on`:
    **4/4 failed** at 30.4-30.7 s (`page.goto` / `apiRequestContext.delete: Test timeout of 30000ms exceeded`, the CI
    signature). Its document loads were 2.6-5.3 s, the first two runs at 2.6-3.7 s, the CI failing band.
  - FIXED (HEAD), both split tests, `--repeat-each=5 --trace on`, same load: **10/10 passed**. Grantee test
    17.8 / 20.0 / 20.7 / 18.4 / 18.2 s (max 20.7). Owner-row test 12.2-17.2 s (max 17.2). Their document loads were
    2.2-4.7 s, as heavy as or heavier than CI's failing leg. That leaves at least 9.3 s of headroom on the 30 s budget
    at a load that reproduces the CI failure. C1 is met.
  - For reference, the unfixed test under ambient load only had 1.0-1.6 s document loads and passed 4/4 at 14.3-16.0 s.
    So the failure needs the slow-leg load, which is consistent with H0.
- **AC3 on the merged HEAD.** The full spec file, `--repeat-each=10 --workers=2`, plain (under ambient load average
  ~15-21): **60 passed (4.8 m)**. Grantee 8.5-17.8 s, owner-row 6.4-13.1 s, evidence tests 6.5-13.9 s.
  `userCleanup: removed 0 of 110 conversation folders, 0 failed`. HEL-2049's guard did not refuse anything.
- **Static gates on the touched file.** `eslint --max-warnings=0` rc 0, `prettier --check` clean, `tsc --noEmit -p
  e2e/tsconfig.json` rc 0. The file is 226 lines.
- **What the merge could break.** The spec imports only `./support/auth`, `./support/evidencePath` and
  `./support/resourceFolders`. The full-file run on the merged HEAD exercised the new db.cjs path through teardown
  cleanup, and it was green.
- **UI judgment.** Not applicable: no `frontend/**` change. The palette UI behaviour is unchanged (test-only fix).

Cleanup: load stopped by exact PID (all 10 PIDs confirmed gone), scratch worktree `skeptic-unfixed` removed (`git
worktree list` shows none), servers stopped (`stop-servers.sh` printed `STOPPED ports=7550,10457`). The traces and
parser are in the main checkout's `.concertino/scratch/HEL-2118/` (`sk-*`).

### Verdict: CONFIRM

### Non-blocking notes

- The evidence `.txt` files calibrate by loop count. The evaluator already noted that page-load time is the stable
  reference. One line in root-cause.md giving CI's failing document-load band (about 1.6-3.5 s per navigation) would
  make the probe reproducible on another day.
- The grantee test is still the longest one, at about 18-21 s under CI-failing load. If steps are added later, it
  should be re-measured.
- `openPalette`'s first press lands before the keydown listener after a fresh `goto` (incidental, about 0.3 s). This
  is correctly left out of scope.
