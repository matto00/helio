## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed head: 25c0fb5cdc81424d044a9905719d93a221984dfb (`git rev-parse HEAD` in the worktree; the PR #1365 head is the same, still a draft).
Review base, resolved live with `resolve-review-base.sh` (main, origin): eb0f0225ec95991830faf51b9c32dbb5d165d5bc. This equals
`git merge-base HEAD origin/main`. `git diff --stat eb0f0225e origin/main -- backend` is empty: main has moved since the base (275e6a7b7, badce8831),
but neither commit touches backend.

### What I verified (with evidence)

1. **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/split-api-root-test-files/HEL-1976`.

2. **Scope of the diff** (`git diff --name-status eb0f0225e...HEAD`, outside this change dir):
   - 31 files added and 29 modified, 59 of them `.scala`.
   - The one non-Scala file is `backend/project/test-suite-weights.tsv`.
   - The only `backend/src/main` edit is a one-line scaladoc pointer in `PipelineStepConfigCodec.scala:51`. It is a comment, not code, and it is allowed by D7.
   - Every changed path is listed in `files-modified.md` (my loop found no missing path).

3. **Line counts:** I ran `wc -l` on all 59 changed Scala files at the head. The largest is `ApiRoutesAppearancePatchSpec.scala` at 390 lines, so every file is at or under 400. This matches `evidence/line-counts-after.txt`.

4. **Verbatim check, run independently** (my own script, `.concertino/scratch/HEL-1976/skeptic-final/scripts/lines.py`):
   - Method: for each of the 14 originals, I compared the multiset of trimmed non-blank lines in the base blob against the union of its head files (spec classes plus support). `private`/`protected` prefixes and brace-only lines are normalised.
   - Lines present only at the base: just class-header continuations (`with BeforeAndAfterAll {` and similar), `object ExistenceNotLeakedRoutesSpec {` (renamed to `ExistenceNotLeakedRows`), the `@volatile private var afterWrite` widened to `protected` in the FormSubmit support, and imports.
   - Lines present only at the head: just new class and trait headers, repeated subject lines and the `HEL-1976:` scaladoc headers. The repeated subjects are `"ApiRoutes" should {` x5 and `"GET /api/auth/google/callback happy path" should {` x1, as D1 requires.
   - Result: no assertion, fixture or helper line was added, dropped or duplicated across files, so no helper was copied (D2).

5. **Test order and grouping** (my own script, `order.py`):
   - Every new class's static test sequence is in the original relative order. The head total equals the base total for all 14 originals (ApiRoutesSpec 174 = 174).
   - **ApiRoutesSpec's 11-way split** is 11 contiguous original-index ranges: 0-19, 20-36, 37-45, 46-58, 59-66, 67-77, 78-107, 108-127, 128-143, 144-159, 160-173.
   - **AuditMutationInstrumentationSpec is grouped non-contiguously:**
     - `AuditMutationInstrumentationSpec` = originals 0-8 plus 21-24 (the teardown block).
     - `BatchAndActorSpec` = 9-19.
     - `RefreshSpec` = 20 (MFA via PAT) plus 25-32.
   - I read the base blob of AuditMutationInstrumentationSpec:
     - `audit_events` is append-only and never cleaned.
     - The teardown tests (base lines 873-990) scope every audit read by a per-test `UUID` tag, using `eventuallyAuditRows`/`allAuditRows` filtered on `resourceId.contains(tag)`.
     - The MFA-via-PAT test (base lines 826-871) inserts its own random user and asserts only on `actorUserId.contains(realUserId)`.
     - Every other test starts with `cleanDb()`.
     - So the reordering cannot change any assertion. This confirms the C4 record.
   - **ApiRoutesSpec's non-cleaning tests** (46, listed with an awk pass over the base blob): only three new classes start with tests that run no `cleanDb()`.
     - `ApiRoutesSpec` starts with health.
     - `ApiRoutesImportRoundTripSpec` starts with originals 59-60, the import rejections. They return 400 on payload validation; I read base lines 1475-1522.
     - `ApiRoutesProtectedAndRegisterSpec` starts with the 401s and the static catalog and shape-expand reads (base lines 2155-2350).
     - None of these depends on users 99/98 being present. This matches the C10 record.
   - **DashboardPanelAclGrantsSpec query-plan pair:**
     - The tests are at lines 140-230 of the head file. They seed their own dashboard, panel and grant, then EXPLAIN on `resource_permissions`.
     - They now run after 9 tests instead of 39, on a fresh DB with fewer rows. With fewer rows, the planner is less likely to have analysed the table into a seq-scan choice, so this is the safer direction.
     - They passed in all three CI runs examined below.

6. **CI JUnit comparison (D5.5):**
   - Method: a report counts only if its suite `timestamp` falls inside its own shard job's start..completion window. My script is `junit.py`. Downloads went into my own empty dirs and were deleted after counting.
   - **Base run 47328612197**: PR #1361 head f91f1a9bb, attempt 1, all green.
     - Its checkout log shows `Merge f91f1a9bb into 7856c18dc`. 7856c18dc is an ancestor of f91f1a9bb, so the tested tree is f91f1a9bb.
     - `git rev-parse f91f1a9bb:backend` = `eb0f0225e:backend` = efe91abb04f2…, so the backend tree equals the base.
     - Counts: 947 fresh reports (2,604 stale), 947 suites, no duplicate suite, 11,727 testcases, all succeeded.
   - **PR run 47349786402**: head ba71cf199, tested as `Merge ba71cf199 into badce8831`. badce8831 has no backend change since the base.
     - Counts: 966 fresh reports (2,667 stale), 966 suites (947 + 19 new classes), no duplicates, 11,727 testcases, all succeeded.
   - **Head run 47354949579** (25c0fb5cd):
     - Shards 0, 1 and 3 are from attempt 1.
     - Shard 2 is from **attempt 2**: artifact 15854661173, job 145132070607, window 14:56:25-15:06:13Z. Attempt 2 completed `success`; all 17 jobs succeeded.
     - Counts: 966 fresh reports, no duplicates, 11,727 testcases, all succeeded.
     - The failure in attempt 1's backend (2) (job 145116869766) was only `RowCapReadPathsSpec "should extract its head of rows inside the permit: ACQUIRED, the request, EXTRACT, then RELEASED"`. It is the C11-listed flake (`Tests: succeeded 3325, failed 1, canceled 1`), and one rerun was used.
   - **Results:**
     - The multiset of test names (subject plus title, without classname) is **identical** between the base run and the PR run, and between the base run and the head run: 11,727 names, 11,719 distinct, empty `diff`.
     - The classname-qualified multisets of the PR run and the head run are identical.
     - The classname moves between the base and PR runs match `evidence/redistribution-table.txt` exactly. For example: 154 tests leave `ApiRoutesSpec` and 154 arrive in the ten new ApiRoutes classes; 20 leave `AuditMutationInstrumentationSpec` and 11 + 9 arrive.

7. **Weights (C5):**
   - I recomputed every one of the 33 touched rows as fresh JUnit `time` from run 47349786402 plus `max(1.0, setup)`, with setup taken from `evidence/per-class-setup-times.txt`.
   - **33 of 33 equal the committed values** (tolerance 0.002). For example, ApiRoutesSpec 5.639 + 2.5 = 8.139, and MfaApiRoutesSpec 18.113 + 4.1 = 22.213.
   - The weights diff touches exactly those 33 suite rows plus one `#` header comment that names run 47349786402 and the formula.

8. **Leg times ("Compile and test" step), head run 47354949579** (step started_at/completed_at from the jobs API):

   | Leg | Time | Source |
   |---|---|---|
   | backend (0) | 448 s | attempt 1 |
   | backend (1) | 338 s | attempt 1 |
   | backend (2) | 521 s | attempt 2; attempt 1 took 518 s before the flake failure |
   | backend (3) | 426 s | attempt 1 |

   - All four legs are under 560 s and 660 s. The slowest is 521 s, which leaves 39 s of headroom to the 560 s signal.
   - Run 47349786402 (ba71cf199), confirmed independently: 513 / 512 / 370 / 395 s, matching the claim.

9. **Parent epic id:** I looked up HEL-1948's parent id read-only in Linear. A grep for it found 0 hits in each of: the commit messages eb0f0225e..HEAD, the branch name, the whole diff, the untracked `evaluation-2.md`, the PR #1365 title and body, and `.concertino/runs/HEL-1976/`. The PR body names only HEL-1976 ("Closes") and HEL-1948 ("Part of").

### Verdict: CONFIRM

### Non-blocking notes
- The PR body is still the draft placeholder. At delivery (task 4.2/4.3, C8) it must carry:
  - head run 47354949579's leg times above, with backend (2) attempt 2 = 521 s;
  - the named one-time `gh run rerun --job 145116869766` for the C11 RowCapReadPathsSpec flake;
  - the before/after line counts;
  - the 14-file pointer-edit count, including the one main-code scaladoc;
  - the HEL-1936 note: the slowest leg is 521 s. That is below 4d's 524-532 s, despite the 19 extra classes.
- `evaluation-2.md` is untracked in the worktree. Commit it with the delivery artifacts.
- The DashboardPanelAclGrantsSpec EXPLAIN pair is still planner-sensitive in principle; that was already true before the split. It is not a finding for this PR.
