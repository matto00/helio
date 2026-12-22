## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 2e9a4eaffeceaeaa5a3c2c4f65ec03e85291460b. Base resolved live with resolve-review-base.sh (main/origin):
a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6. Commits: 88554a738 (red), 2e9a4eaff (fix). Worktree clean except the untracked
evaluation-1.md.

### What I verified (with evidence)

- **Spawn-cwd guard:** assert-cwd.sh returned `READY ... branch=bug/connector-authkind-change-credential/HEL-2228`.
- **The red is real and was committed before the fix.** `git show --stat 88554a738` lists no `src/main` file: only the new
  spec, the planning artifacts and the red evidence. `git diff --stat 88554a738 2e9a4eaff` does not list
  ConnectorAuthChangeCredentialSpec.scala, so the spec is byte-identical between the red and fix commits. evidence/red-run-base.txt
  is verbatim sbt output: `Tests: succeeded 5, failed 4`. The 4 failures are the three retire cases (lines 53, 65 and 74: the
  old id is unchanged, and the old credential meta is still present) and the rollback case (line 139: no exception, because the
  base never retires). The 5 keep/refuse cases pass on the base, as they should.
- **Live red on the base commit:** evidence/live-red-base.txt (base a7a4c4c5d) records a bearer->oauth2 PATCH that returned HTTP
  200, kept the same bound credential id, and left the old row count at 1. It uses ids and counts only.
- **Fresh green run (mine):** `nice -n 19 sbt -J-Xmx3g "testOnly ConnectorAuthChangeCredentialSpec ConnectorCredentialUseSpec
  ConnectorRepository* ConnectorEntity* ConnectorCredentialRepositorySpec"` with HELIO_TEST_JVM_XMX=2g and the lane DATABASE_URL
  exported in the same command. Result: exit 0, `Suites: completed 6`, `Tests: succeeded 44, failed 0`,
  `[hel1468-guard] failed=0 aborted=0`. All 9 HEL-2228 cases and the 3 rule cases are listed as passed. Output:
  /home/matt/Development/helio/.concertino/scratch/HEL-2228/skeptic-final-sbt.txt (kept as scratch, not evidence).

#### Acceptance criteria, traced

1. **When the auth kind changes to one that uses no stored secret, the old secret is deleted.**
   - ConnectorEntityService.scala:158-162 sends the PATCH to `updateRetiringCredential` when
     `ConnectorCredentialUse.retiresSecret(existing.config, merged)` holds.
   - ConnectorCredentialRetirement.scala:46-58 then works on the row locked `FOR UPDATE` (owner-scoped) and re-checks
     `retires(locked.config)`. In order, it writes the config, inserts an empty credential, repoints `credential_id`, deletes the
     old id taken from the locked row, and re-reads the row.
   - The tests prove bearer->oauth2, bearer->none and api_key->none end to end against Postgres: the old row is gone
     (`credentialRepo.get == None`), the owner holds exactly one credential (the new id), the new credential decrypts to "", and
     the connector is not pending.
   - api_key->oauth2 is covered only by the pure rule spec. It uses the same path. MET.
2. **Red first on a live lane DB.** Met: see live-red-base.txt above.
3. **Every allowed transition checked.** I checked transitions.md against the code.
   - The only reader of a connector credential is `RestConnectorResolver` (RestConnectorResolver.scala:74-87).
   - `BigQueryConnectorDriver:120` decrypts a source-level `config.credentialId`, which SourceBigQueryOps creates and owns. It is
     never a connector's credential, so deleting a connector's credential cannot orphan a BigQuery source.
   - `oauth2 -> *` is refused by `leavesOAuth` (ConnectorEntityService.scala:140, 149-150), so the driver's "oauth2->bearer" is
     correctly reported as unreachable. A test (`still refuse an oauth2 connector ...`) covers it.
   - The table lists the missing-key, unknown-string, pending, none->bearer and bigquery/SQL rows. MET.
4. **Same transaction; a forced failure after the delete keeps the old credential.**
   - The test overrides `deleteAction` as `super.deleteAction(id).flatMap { n => count; DBIO.failed(...) }`, so the real DELETE
     runs first. It asserts `deletesRun == 1`, then checks that config, baseUrl and credentialId are unchanged, that the owner's
     credentials are exactly `Seq(oldId)` (the minted empty row was rolled back too), and that the old row still decrypts to its
     fixture.
   - This test would fail if the delete ran in its own committed transaction, or if the config update were committed separately.
   - Everything runs inside one `ctx.withUserContext(...)` DBIO, the same mechanism as `rotateCredential`
     (ConnectorRepository.scala:226-248). MET.
5. **No credential value in logs, test output or evidence.**
   - I grepped all five evidence files for `secret-fixture`, `password=`, `Authorization: Bearer`, `sk-ant`, `BEGIN PRIVATE`,
     `CONNECTOR_MASTER_KEY=`, `ANTHROPIC_API_KEY=`, `LINEAR_API_KEY`, `ghp_` and `ya29.`. Every count is 0.
   - The only JDBC URLs are embedded-Postgres `?user=postgres`, with no password. MET.
6. **Contract and skill updated if they describe credentials on an auth-kind change.**
   - SKILL.md gains one bullet stating the rule, and corrects the oauth2 refusal wording to "an `oauth2` connector's `authType`".
   - No request or response shape changes, so no schema delta is needed.
   - The spec delta under the change dir matches the implementation, including D1a (the new `authType` must be named explicitly).
     MET.

#### Iron Laws

- **Systematic debugging:** the root cause is recorded in design.md Context: `ConnectorRepository.update` never touches
  `credential_id`. The live red run probes it. The regression spec was red on the base for exactly the retire and rollback
  cases.
- **Parked mutation:** the in-tree mutation run was refused by the permission system and is parked for the driver. I did not
  attempt it in any shape.
  - The base-commit red is an adequate substitute for "service routing reverted": the spec is byte-identical across both
    commits, and 4 of its 9 cases go red without the routing.
  - The rollback guard is not proven by a red run. That it would fail under a two-transaction implementation is reasoned from its
    assertions, not measured. I judge the reasoning sound, because the assertions check row existence and the decrypt directly.
- **Verification:** see my fresh run above. Both commits were made with `--no-verify`. Each commit message discloses this,
  citing CON-313: root eslint fails only on the gitignored rendered scripts. evaluation-1.md records the other hook steps as run
  by hand. No TS or frontend file changed.

#### Scope and overlap

- The diff touches no route file and no GoogleSheetsOAuthRoutes.scala, so it does not overlap PR #1554 (HEL-2216).
- There is no migration and no frontend change.
- ConnectorRepository.scala grows 377 -> 388 lines, under the ~400-line limit, and the new files are small.

#### UI

The diff has no `frontend/**` change, and no response or shape change reaches the UI (the response has no credential flag; `pending`
is unchanged and stays false). I did not start servers: the step does not apply.

### Verdict: CONFIRM

### Non-blocking notes

- evidence/live-green-head.txt is headed `== base commit: 88554a738...`. It was actually run on the uncommitted fix on top of the
  red commit, so the label is misleading. The PR body should say so. The committed spec plus my fresh run at 2e9a4eaff are the
  load-bearing green evidence, not that file.
- The evidence directory adds about 7.6 MB of green sbt logs (green-run-wide.txt is 6.9 MB). The archive already holds files of
  this size (for example 7.7 MB in 2026-12-21-bound-bigquery-read-total), so this is within precedent. Still, only the red output
  must be committed.
- `ConnectorRepository.toDomain` is now public in the companion object. `private[sources]` would be enough.
- No test covers the locked-row re-check (a concurrent PATCH between the service's read and the `FOR UPDATE` lock). The code is
  simple and fails safe: a mismatch falls through to a plain update that keeps the secret.
- Possible follow-up (the driver decides; I filed nothing): after a retire, a later move back to `bearer`/`api_key` leaves the
  connector on an empty credential until it is rotated. A `none` connector already behaves this way, and transitions.md records
  it.
