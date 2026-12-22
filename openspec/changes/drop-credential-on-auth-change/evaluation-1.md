## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 2e9a4eaffeceaeaa5a3c2c4f65ec03e85291460b (red 88554a738, fix 2e9a4eaff), base a7a4c4c5d (resolved live by
resolve-review-base.sh). Worktree clean at review time.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC "the old secret is deleted": `ConnectorEntityService.update` (ConnectorEntityService.scala:158-162) routes an explicit
  bearer/api_key -> none/oauth2 PATCH through `ConnectorRepository.updateRetiringCredential`, which locks the row, writes the
  config, inserts an empty credential, repoints and deletes the old row (ConnectorCredentialRetirement.scala:46-58). Proven by
  the three retire cases in ConnectorAuthChangeCredentialSpec and live in evidence/live-green-head.txt (old row count 0,
  new id bound, not pending).
- AC red first, live: evidence/live-red-base.txt, run on base a7a4c4c5d, shows the bound credential id unchanged and the old
  row count 1 after a bearer -> oauth2 PATCH (HTTP 200). Ids and counts only.
- AC red before implementation: commit 88554a738 contains only the spec file, planning artifacts and red evidence (no
  `src/main` file); evidence/red-run-base.txt is verbatim sbt output (compile warnings, Flyway log, ScalaTest lines,
  `[hel1468-guard] ScalaTest summary: failed=4`, `Tests: succeeded 5, failed 4`). The 4 reds are exactly the 3 retire cases
  and the rollback case; the 5 keep/refuse cases pass on base, as they should.
- AC every transition checked: transitions.md lists bearer/api_key -> oauth2/none, bearer<->api_key, same kind, missing key,
  unknown string, none -> bearer/api_key, none -> none/oauth2, oauth2 -> anything (400), pending, bigquery/SQL. Checked
  against code: `RestConnectorResolver.storedCredentialFor` (RestConnectorResolver.scala:73-87) is the only connector
  credential decrypt; `BigQueryConnectorDriver.scala:120` decrypts `config.credentialId` (source-level), as the survey says.
  The driver's "oauth2 -> bearer" claim is correctly reported as unreachable (`leavesOAuth`, ConnectorEntityService.scala:140).
- AC same transaction, rollback proven: the rollback case overrides `deleteAction` as `super.deleteAction(id).flatMap { n =>
  count; DBIO.failed(...) }` (ConnectorAuthChangeCredentialSpec.scala:124-130), so the real DELETE executes first, and asserts
  `deletesRun == 1`, then config/baseUrl/credentialId unchanged, credential list exactly the old id, and the old row still
  decrypts to its fixture. This is the D4 shape, not the HEL-1338 never-runs shape.
- AC no credential value in output: `secret-fixture` occurs 0 times in all five evidence files and in my own run output;
  `check:no-credential-leak` passes. Fixture values are compared in-test only.
- AC contract: SKILL.md gains one bullet stating the rule and corrects the oauth2 refusal wording; no `schemas/` or
  `openspec/specs` wording on credential-on-PATCH exists (no request/response shape change).
- Tasks all checked and match the diff. Spec delta matches the implementation, including D1a (explicit key only).
- Scope: no file outside the change's plan. No route file touched, so no overlap with PR #1554 (HEL-2216).
- CONSTRAINTS in workflow-state.md: empty list; nothing to honour beyond the brief.

### Phase 2: Code Review — PASS
Gates (my own fresh runs, in WORKTREE_PATH, CLEAN_WORKTREE not set):
- `nice -n 19 sbt -J-Xmx3g "testOnly <15 suites>"` with HELIO_TEST_JVM_XMX=2g and the lane DATABASE_URL: the HEL-2228 spec,
  ConnectorCredentialUseSpec, ConnectorRepository*, ConnectorEntity*, api.routes.sources.Connector*,
  GoogleSheetsConnectorRoutesSpec, ConnectorCredentialRepositorySpec, CombinedApplyProposalRollbackConnectorSpec:
  exit 0, `Suites: completed 15`, `Tests: succeeded 120, failed 0`, `[hel1468-guard] failed=0 aborted=0`. All 9 HEL-2228
  cases and the 4 rule cases listed as passed. (Output kept at .concertino/scratch/HEL-2228/eval1-sbt.txt, not evidence.)
  A full `sbt testFull` was not run by me; the executor's evidence/green-run-wide.txt (101 suites, 988 passed, 0 failed)
  covers the connector/source shards. CI runs the full suite.
- Hook steps by hand: check:scala-quality, check:no-credential-leak, check:openspec, check:spec-structure, check:schemas,
  check:repo-integrity, format:check: all exit 0. Root `npm run lint` skipped: known CON-313 failure on gitignored rendered
  scripts only; no frontend/TS file changed.
- Skipped hooks (CON-185): both commits were made with `--no-verify`, disclosed in each commit message with the reason
  (CON-313) and the steps run by hand. Disclosed, not a finding.
- File sizes: ConnectorRepository.scala 377 -> 388 (under ~400), ConnectorEntityService.scala 235 -> 240, new files 20/63/
  34/151. No file crosses the limit.
- Code quality: the retire decision is re-evaluated against the row locked FOR UPDATE and the old id comes from that row
  (D2a); a pending row falls through to a plain update and never runs the empty insert (test covers it). Insert -> repoint ->
  delete order mirrors `rotateCredential`, as RESTRICT requires. The rule reuses `ConnectorAuthType.*.wire`. No dead code,
  no TODO, no untyped escape hatches.
- Mutation: the in-tree mutation run was refused by the permission system and is parked for the driver; not retried here.
  The base-commit red run serves as the "service routing absent" mutation (4 of 9 red).

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change (the spec delta lives under the change dir).

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- evidence/live-green-head.txt is headed `== base commit: 88554a738...`, but it was run on the uncommitted fix on top of the
  red commit (file time 04:45, before fix commit 2e9a4eaff). The label reads as if the red commit itself retired the
  credential. Say "HEAD 88554a738 + uncommitted fix (committed as 2e9a4eaff)" in the PR body, or re-run it at 2e9a4eaff.
- `ConnectorRepository.toDomain` is now public in the companion (ConnectorRepository.scala:344); `private[sources]` would be
  enough for its only new caller.
- No test exercises the locked-row re-check (a concurrent PATCH that changes the stored kind between the service read and the
  lock). The code path is simple, but transitions.md's "No remaining race" claim rests on reading the code, not on a test.
- api_key -> oauth2 is covered only by the pure rule spec, not end to end; the path is identical to bearer -> oauth2.
- Follow-up candidate (not filed): transitions.md notes `none -> bearer/api_key` leaves the connector on an empty credential
  that sends an empty token until rotated. This behaviour predates the change and is out of scope; the driver can decide.
