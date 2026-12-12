## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 3717c1150fe1c1a32e713803cd0e47e93f250f96 (base b5380d7c1, resolved live with resolve-review-base.sh).
Diff: three test specs under `backend/src/test/scala/com/helio/services/patchsets/` plus change artifacts. No production
code change (`git diff base...HEAD -- backend/src/main` is empty).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (test asserts database and user absent): met at three layers. Unit `RefinementPatchSetGateSpec` (two new cases:
  host refusal, TLS refusal); service `RefinementHostGateSpec` (both existing SQL cases now call `assertNoSqlValues` on
  the final 422 message); wired HTTP `RefinementWiredHostGateSpec` (two new SQL cases asserting on the full `422` body).
  Password is checked too, and the TLS refusal is also checked for host and port. Fixture values are distinctive
  (`hel2090dbqxv`, `hel2090userkzw`, `hel2090pwjrn`); the old `app`/`ro`/empty values could not support an absence check.
  The comparison lower-cases both sides, so a value inserted in any case is caught.
- AC2 (a mutation adding either one turns the test red): proven by recorded mutations M1-M4. I re-ran M2 myself (below).
- Tasks 1.1-1.6 all ticked and match the diff. 1.6 (leak fix) did not apply: the absence checks are green on unmutated
  code, so there is no leak.
- Scope: test-only, as planned. The wired-spec SQL cases are a self-approved addition in design.md and match the
  driver brief ("every place the same refusal message is produced").
- Spec delta (`conversational-refinement`, MODIFIED requirement) keeps the base requirement text verbatim, adds
  `database`/`user`/`password` and "a TLS refusal names no host", and adds a scenario. `openspec validate --strict`:
  valid. The code already behaves this way, so the delta describes the shipped behaviour.
- CONSTRAINTS in workflow-state.md: empty list, nothing to honor.
- C12 ordering: the red evidence (M1-M4 .txt) was committed with the tests in 87979ec0d, before the green-run commit
  3717c1150. No production code was changed, so there is no implementation commit to order against. Red here has to be
  mutation-based: an absence assertion on code that does not leak is green by construction. I judge that this meets C12
  and the ticket's acceptance.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (my own fresh runs, in WORKTREE_PATH, lane DB `helio_hel2090`, `nice -n 19 sbt -J-Xmx3g`, no pipes or redirects):
- The three spec files on unmutated code: `Suites: completed 3, aborted 0` / `Tests: succeeded 26, failed 0` / EXIT=0.
  The new tests are present by name: unit "name no database, user or password in a sql host refusal" and "name no
  database, user, password, host or port in a sql tlsMode refusal"; wired "refuse an inline sql root whose host was not
  typed ..." and "refuse an inline sql root with tlsMode insecure and no consent ...".
- Independent mutation M2 re-run (the run the executor self-reported as redirected to /dev/null): temporary edit of
  `RefinementPatchSetGate.refusal`'s `Sql(c)` host branch to `.map(m => s"$m ${c.user}")`. Result: `Tests: succeeded 23,
  failed 3`, EXIT=1. The 3 failures are exactly the predicted host-refusal set: service "open no connection to a host
  the user never typed (control: typed host)", wired "refuse an inline sql root whose host was not typed ...", and unit
  "name no database, user or password in a sql host refusal". Each failure message shows the appended
  `hel2090userkzw` substring. I reverted with `git checkout -- <file>`; `git diff backend/src/main` is empty and
  `git status` is clean afterwards.
- `npm run check:scala-quality`: EXIT=0. `npm run check:openspec`: EXIT=0.
- `sbt testFull` (full suite) was not run: the diff touches three test files only and no production code, and the
  driver constraints require shards that fit the 600 s timeout. The three affected suites were run in full.

Mutation evidence adequacy:
- M1 and M2 were taken from sbt test-report XML (stdout truncated by the tool). M2 also broke the "no redirects" rule,
  which the executor reported. My M2 re-run reproduces its recorded result exactly, so the breach did not affect the
  evidence. M1 differs from M2 only in the interpolated field (`c.database` instead of `c.user`) and goes through the
  same helper. Its recorded red set and failure text are consistent with this.
- M3/M4 (TLS branch) come from sbt stdout summary lines. Each shows the predicted 3 TLS-case failures and 23 passes.

Code quality:
- Files: 164 / 210 / 155 lines, all under the ~250 soft budget. No inline FQNs (scala-quality passes). No TODO/FIXME.
- Tests are meaningful. The absence checks always run on a real refusal: each case first asserts the refusal is
  present (`include("host:port")` or `include("tlsMode")`, a `422`, zero SQL accepts). So a mutation that removed the
  gate entirely could not make them pass vacuously. The wired spec's zero-accept assertion has no in-file admitted
  control; a comment points to the service spec's controls, as design D3 notes.
- `refine(...)` gained `patchSet`/`message` parameters with defaults equal to the old hardcoded values, so the existing
  REST case is unchanged.

### Phase 3: UI Review — N/A
No file matches the UI triggers (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The spec delta
lives under `openspec/changes/`. No servers were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- All three specs repeat the same three constants and the same `assertNoSqlValues` helper. A small shared test object
  (e.g. in the existing `PatchSetSpecSupport`/fixture area) would keep the values in one place. Design D2 allows
  per-spec copies, so this does not block.
- `green-run.txt` is a curated excerpt: it lists the new test names but omits most other test lines. The
  `Tests: succeeded 26, failed 0` summary line is what carries the claim, and my independent run matches it.
