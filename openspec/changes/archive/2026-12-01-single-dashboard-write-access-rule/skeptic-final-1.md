## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `57a6b3f1c402b87d2a5690c997c47f29c537b3a7` against the live-resolved base `5e6f512ac55932382be03530eadfb52dbefd4c6f` (`resolve-review-base.sh`, exit 0).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/single-dashboard-write-access-rule/HEL-1914`.
- **Diff scope:** `git diff --stat BASE...HEAD` touches three backend files: `DashboardWriteAccess.scala`, `DashboardWriteGuard.scala`, and the rename `DashboardWriteAccessParitySpec.scala` to `DashboardWriteAccessSpec.scala` (76% similarity). Everything else is change-dir artifacts. The diff touches no migration, no race spec, no RLS spec, no `ExistenceNotLeakedRoutesSpec` and no `RaceDashboardGuard`.
- **AC1, every site calls one function:** `DashboardWriteGuard.Enforced.require` is now the single line `DashboardWriteAccess.requireAction(dashboardId, actor)` for every `site`. `currentAction` is the V150 `SELECT helio_dashboard_write_access(...)` mapping, with the body of the old `currentActionDefiner` unchanged. The Slick predicate, both `*Definer` names and their imports are gone. A grep of the worktree for `currentActionDefiner|requireActionDefiner|DashboardWriteAccessParitySpec` finds only change-dir docs and V150's header comment. That comment is stale, but V150 must never be edited.
- **AC1, parity spec turned into a direct test:** `DashboardWriteAccessSpec` asserts that each of the six states gives its expected answer through `currentAction` (privileged pool) and through the raw function on three connections (superuser, privileged, and the NOBYPASSRLS app pool under an unrelated user).
- **Behaviour equivalence (my own trace, not taken from the reports):**
  - The old Slick predicate used `headOption` over named grants with no ordering. V150 uses `ORDER BY (role='editor') DESC LIMIT 1`. These could only diverge if one grantee held several grants. V16 makes that impossible: `CONSTRAINT unique_grantee_per_resource UNIQUE (resource_type, resource_id, grantee_id)`, and no later migration drops it.
  - `role` is CHECKed to `viewer` or `editor`, so "any other role is viewer" maps the same way in both.
  - The public branch (`grantee_id IS NULL AND role='viewer'`), the gone branch and the owner branch match one for one.
- **EXECUTE / pool:** the six HEL-1889 sites run under `withSystemContext` (`privilegedDb`, `SET [LOCAL] ROLE helio_privileged`, per `DbContext.scala:63` and `Database.scala:38`). V150 re-owns the function to `helio_privileged`, so those sites run it as its owner. No new grant is needed.
- **Third RLS shard, which the evaluator did not re-run.** I ran all 17 specs with `sbt -J-Xmx3g testOnly`, `nice -n 19`, lane DB env and embedded PG: `Total number of tests run: 84`, `Tests: succeeded 84, failed 0`, exit 0. The output is in `.concertino/scratch/HEL-1914/skeptic_shard3.out`. All 21 `*RlsSpec*` files in `backend/src/test` fall into shards 1, 2 and 3. They run as a real NOBYPASSRLS role; for example `FormSubmitEditorRlsSpec` creates `helio_app_test NOSUPERUSER` and runs its app pool with `SET ROLE helio_app_test`.
- **Core race, guard and RLS specs after the change:** I ran the shard-1 list plus `ExistenceNotLeakedRoutesSpec` and `FormSubmitEditorRlsSpec`: `Total number of tests run: 177`, `succeeded 177, failed 0`, exit 0. That is 98 + 67 + 12, which matches the per-file counts in `after-counts.txt`. The output is in `.concertino/scratch/HEL-1914/skeptic_shard1.out`.
- **The red evidence is genuine.** I re-applied M1 myself: in V150 I replaced the named-grant `RETURN CASE ...` with `RETURN 'editor'`, then ran the unedited `DashboardWriteGrantRaceSpec`.
  - Result: 18 run, 12 succeeded, 6 failed, all six `should refuse an editor downgraded to viewer with 403 view-only and write nothing *** FAILED ***`. The output is in `.concertino/scratch/HEL-1914/skeptic_m1.out`.
  - The executor's `red-first-m1-before.txt` records 18/18 green under the same mutation before the move. So HEL-1889's sites now really consult V150, and the unedited specs catch a defect inside it.
  - I reverted the mutation with `git checkout`. `git diff --exit-code HEAD -- backend` was clean, and the 177-test green run above was taken after the revert.
- **CONTRIBUTING refactor discipline:** the change is structural only. Call sites, lock order, check position and pools are unchanged, and the scaladoc was updated to match. No `site`-dependent behaviour remains, and no site depended on it.
- **Not re-run by me:** the 12-shard full suite (`full-suite.txt`, 10791 succeeded). The change is confined to one function that the specs I ran exercise directly, so I accept the executor's recorded totals as supporting evidence only.
- **UI:** none. There are no `frontend/**` changes, so I did not start servers.

### Verdict: CONFIRM

### Non-blocking notes
- V150's header comment still names `DashboardWriteAccess.currentAction` as "the Scala predicate" and refers to `DashboardWriteAccessParitySpec`. It cannot be edited (Flyway checksums). A later migration that touches the function could refresh the comment.
- The `DashboardWriteAccessRevoked` scaladoc still says "privileged (RLS-bypassing) dashboard write". The HEL-1898 sites also raise it from app-pool writes. This wording predates the ticket.
