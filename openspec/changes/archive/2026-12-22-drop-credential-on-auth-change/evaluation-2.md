## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: a4f00136f57569422fbb986019ecb0ce65a369d3 (cycle-2 red ed3fd67c2, fix a4f00136f; also on the branch: the
squashed cycle-1 commit 99df00ec1, the archive commit a8a0e2dd6, and a merge of origin/main 6e2975fd5 bringing in HEL-2231).
The review base was resolved live as 991907455 (origin/main). The worktree was clean at review time.

### Phase 1: Spec Review — FAIL
Issues:
1. `.claude/skills/helio-api-contract/SKILL.md:71` (the HEL-2228 bullet) points readers to
   `openspec/changes/drop-credential-on-auth-change/transitions.md`. The archive commit removed that path, so the link is now
   dangling. It is the only `openspec/changes/...` pointer in that skill that does not exist (checked with `[ -e ]` on every
   pointer). The other three already use `openspec/changes/archive/<date>-<name>/...`.

Verified (cycle-2 scope):
- **Red really fails on ed3fd67c2's code.** I ran the spec myself in a throwaway `git worktree add --detach` of ed3fd67c2,
  using `nice -n 19 sbt -J-Xmx3g`, the lane DB and `HELIO_TEST_JVM_XMX=2g`, and removed the worktree afterwards. Result:
  `Tests: succeeded 13, failed 6`, `[hel1468-guard] failed=6`. The 6 failures are exactly the stored missing/unknown/none x
  oauth2/none retire cases. This matches the committed `evidence/red-run-stored-kind.txt`, which is verbatim sbt output.
  ed3fd67c2 changes only the spec file relative to 6e2975fd5, so its code is the pre-fix code.
  `evidence/live-red-stored-kind.txt` (HEAD 6e2975fd5) shows `old_row_count=1` in all 6 cases, by id and count only.
- **Rollback test still runs the real delete.** The bearer -> oauth2 path now passes `holdsSecretAction` (true for a
  non-empty bearer secret) before reaching `deleteAction`. The test still overrides `deleteAction` as
  `super.deleteAction(id).flatMap { ...; DBIO.failed }` and asserts `deletesRun == 1`. It passed in my run.
- **`holdsSecretAction` never exposes a value.** In `ConnectorCredentialRepository.scala:97-103` the return type is
  `DBIO[Boolean]`. It does `decrypt(...).fold(_ => true, _.nonEmpty)`, so the plaintext never leaves the expression and
  nothing is logged. An undecryptable row counts as holding a secret. It is read inside the same user-context transaction,
  after the `FOR UPDATE` lock on the connector row.
- **Item 3: no legitimate client PATCHes a config without `authType`.** `helio-mcp` has no connector PATCH (it uses only
  `/api/connectors/pending`). The only frontend caller is `EditConnectorModal.tsx:64-68`. It sends `config` only when the
  headers changed, and then as `{...connector.config (minus implicit), defaultHeaders}`. So it echoes the stored `authType`,
  and a config without `authType` is sent only when the stored config already lacks one. A UI edit therefore retires only
  when the stored kind is already `none`/`oauth2` and the bound credential holds a secret. Nothing reads a secret for those
  kinds, so that is the intended fix and not data loss.
- **Spec, design and docs.** Design D1b, `transitions.md`, the canonical `openspec/specs/connectors/connector-management/spec.md`
  requirement and scenarios, and the SKILL.md wording all match the code. Retirement fires when the sent config names exactly
  none/oauth2 AND the locked credential is non-empty. An empty credential, a pending connector or a PATCH without a config
  takes the plain update.
- **Tasks 5.1-5.5** are checked and match the diff.
- **CONSTRAINTS** is empty.

### Phase 2: Code Review — PASS
My own gate runs:
- **Backend tests:** `nice -n 19 sbt -J-Xmx3g "testOnly ..."` with `HELIO_TEST_JVM_XMX=2g` and the lane `DATABASE_URL` ran
  the HEL-2228 spec, ConnectorCredentialUseSpec, ConnectorRepository*, ConnectorEntity*, api.routes.sources.Connector*,
  GoogleSheetsConnectorRoutesSpec, ConnectorCredentialRepositorySpec and CombinedApplyProposalRollbackConnectorSpec.
  Exit 0: `Suites: completed 15`, `Tests: succeeded 129, failed 0`, `[hel1468-guard] failed=0`.
  `secret-fixture` appears 0 times in that output and 0 times in all six committed evidence files.
- **Hook steps by hand:** check:scala-quality, check:no-credential-leak, check:openspec, check:spec-structure,
  check:schemas, check:repo-integrity and format:check all exit 0. The `--no-verify` on both commits is disclosed with the
  CON-313 reason.
- **File sizes:** ConnectorRepository.scala 388, ConnectorCredentialRepository.scala 218, ConnectorEntityService.scala 241.
  All are under ~400.
- **Code:** the decision moved from the stored kind to the locked credential's content, which closes the reported bypass.
  No credential is churned for empty none/oauth2 re-edits; the test covers this. The now-unused `retires` parameter and the
  `usesStoredSecret` rule were removed, not left as dead code.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala` or `schemas/**` file changed. `openspec/specs/**` changed, but only in prose (the
requirement text). No UI behaviour changed.

### Overall: FAIL

### Change Requests
1. Edit `.claude/skills/helio-api-contract/SKILL.md:71`. In the HEL-2228 bullet, replace
   `openspec/changes/drop-credential-on-auth-change/transitions.md` with
   `openspec/changes/archive/2026-12-22-drop-credential-on-auth-change/transitions.md`. Check that every path in the bullet
   exists. No other change is needed.

### Non-blocking Suggestions
- `evidence/live-green-stored-kind.txt` is headed `HEAD: ed3fd67c2...`, but it ran on the uncommitted fix on top of the red
  commit (the same labelling issue as cycle 1's `live-green-head.txt`). Say so in the PR body.
- `holdsSecretAction` decrypts a secret only to measure whether it is empty. If the credential table ever records an
  emptiness flag or length, use that instead. As written it is fine.
- Carried from cycle 1: no test exercises a concurrent change between the service read and the row lock.
