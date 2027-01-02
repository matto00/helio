# Changed files

## Frontend

- `frontend/src/features/settings/types/accountDeletion.ts` — wire types of the two routes
- `frontend/src/features/settings/services/accountDeletionService.ts` — `GET` and `POST /api/account/deletion`
- `frontend/src/features/settings/ui/DeleteAccountSection.tsx` — the last Settings section and its button
- `frontend/src/features/settings/ui/DeleteAccountSection.css` — dialog text, solid confirm button
- `frontend/src/features/settings/ui/DeleteAccountDialog.tsx` — fields, Google sign-in, blocked state, errors
- `frontend/src/features/settings/ui/DeleteAccountConsequences.tsx` — the texts of `texts.md`
- `frontend/src/features/settings/ui/useAccountDeletion.ts` — reads what to confirm with, posts, maps failures
- `frontend/src/features/settings/ui/SettingsPage.tsx` — mounts the section, scrolls to it from the address
- `frontend/src/features/settings/ui/DeleteAccountSection.test.tsx` — section, texts, fields
- `frontend/src/features/settings/ui/DeleteAccountSection.outcomes.test.tsx` — errors, sign-out, notice
- `frontend/src/features/settings/test/deleteAccountHarness.tsx` — test harness on the real store
- `frontend/src/features/settings/README.md` — folder notes
- `frontend/src/features/auth/state/authSlice.ts` — the "account deleted" notice flag
- `frontend/src/features/auth/state/signOutDeletedAccount.ts` — client sign-out without the logout request
- `frontend/src/features/auth/ui/LoginPage.tsx` — the notice; drops the bounce's return path
- `frontend/src/features/auth/ui/auth.css` — notice style
- `frontend/src/features/auth/utils/authErrorCodes.ts` — `SIGN_IN_INTERRUPTED` login error

## Backend

- `backend/src/main/resources/db/migration/V182__add_account_deletions.sql` — mark, job table, owner_gone
- `backend/src/main/scala/com/helio/api/AccountDeletionWiring.scala` — the two routes and their wiring
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/api/GoogleSheetsWiring.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/api/JsonProtocols.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/api/protocols/auth/AccountDeletionProtocol.scala` — the two routes and their wiring
- `backend/src/main/scala/com/helio/api/routes/account/AccountDeletionRoutes.scala` — the two routes and their wiring
- `backend/src/main/scala/com/helio/api/TwitchWiring.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/app/Main.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountDeletionJobRepository.scala` — account deletion SQL
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountDeletionRequestRepository.scala` — account deletion SQL
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountOwnedRowsRepository.scala` — account deletion SQL
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountSharedRowsRepository.scala` — account deletion SQL
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/LiveAccountGuard.scala` — account deletion SQL
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/OtherUsersPanels.scala` — account deletion SQL
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/README.md` — folder notes
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/EmailLinkTokenRepository.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/MfaRepository.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/ResourcePermissionRepository.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/UserRepository.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineWriteOps.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/sharing/ShareTokenRepository.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/StoredObjectDeletionRepository.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/account/AccountDeletionRequestService.scala` — confirmation, job runner, steps
- `backend/src/main/scala/com/helio/services/account/AccountDeletionService.scala` — confirmation, job runner, steps
- `backend/src/main/scala/com/helio/services/account/AccountDeletionSteps.scala` — confirmation, job runner, steps
- `backend/src/main/scala/com/helio/services/account/README.md` — folder notes
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/auth/AuthService.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/auth/MfaService.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/auth/PermissionService.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/auth/PipelinePermissionService.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/pipelines/PipelineSchedulerService.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/sharing/ShareTokenService.scala` — wiring, D4 guard or hook for the job
- `backend/src/main/scala/com/helio/services/sources/StoredObjectDeletionService.scala` — wiring, D4 guard or hook for the job
- `backend/src/test/scala/com/helio/api/account/AccountDeletionAccessSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionCoverageSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionCredentialUseSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionJobSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionOtherUsersSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionOwnedRowsSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionRaceSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionRetrySpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/api/account/AccountDeletionSeeds.scala` — specs and their harness
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala` — specs and their harness
- `backend/src/test/scala/com/helio/testkit/EmptyClusterList.scala` — specs and their harness
- `backend/src/test/scala/com/helio/testsupport/AccountDeletionHarness.scala` — specs and their harness
- `backend/src/test/scala/com/helio/testsupport/AccountDeletionSharedWorld.scala` — specs and their harness
- `.claude/skills/helio-api-contract/SKILL.md` — documentation
- `docs/feature-flags.md` — documentation
- `docs/user-reference-inventory.md` — documentation
- `schemas/auth/account-deletion-request.schema.json` — wire contract
- `schemas/auth/account-deletion-status-response.schema.json` — wire contract
- `schemas/auth/auth-error-response.schema.json` — wire contract
- `scripts/dev-data/selftest/seeds.mjs` — teardown self-test seed

## Review fixes (run 4)

- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountSharedRowsRepository.scala` — placeholder only while such a root still exists
- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountDeletionJobRepository.scala` — the job that has waited longest is claimed first
- `backend/src/main/scala/com/helio/services/account/AccountDeletionService.scala` — a job with an unrenewed lease gives up its place
- `backend/src/main/scala/com/helio/services/account/README.md` — the same, in the folder notes
- `backend/src/main/scala/com/helio/services/pipelines/PipelineSchedulerService.scala` — corrected comment
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorCompletionTokenRepository.scala` — `LiveAccountGuard`
- `backend/src/main/scala/com/helio/services/sources/ConnectorCompletionService.scala` — its refusal
- `backend/src/test/scala/com/helio/testsupport/AccountDeletionSchema.scala` — user tables from the schema, and one account's rows
- `backend/src/test/scala/com/helio/testsupport/AccountDeletionSharedWorld.scala` — compares every user table
- `backend/src/test/scala/com/helio/api/account/AccountDeletionSeeds.scala` — can fill a second, staying account
- `backend/src/test/scala/com/helio/api/account/AccountDeletionCoverageSpec.scala` — uses the shared table lists
- `backend/src/test/scala/com/helio/api/account/AccountDeletionOtherUsersSpec.scala` — seeds the staying user in every table
- `backend/src/test/scala/com/helio/api/account/AccountDeletionOwnedRowsSpec.scala` — placeholder per owner who still has a root
- `backend/src/test/scala/com/helio/api/account/AccountDeletionJobSpec.scala` — three hung jobs, a fourth runs
- `backend/src/test/scala/com/helio/api/account/AccountDeletionRaceSpec.scala` — no completion link for a closing account
- `backend/src/test/scala/com/helio/api/routes/auth/AuthErrorSeamSpec.scala` — `SIGN_IN_INTERRUPTED` on the wire
- `shared-test-fixtures/auth-errors/sign-in-interrupted.json` — the shared contract
- `frontend/src/features/auth/ui/authErrors.seam.test.tsx` — the web side of it
- `frontend/src/features/settings/ui/DeleteAccountConsequences.tsx` — "Other people" and "Connected accounts" texts
- `frontend/src/features/settings/ui/DeleteAccountSection.test.tsx` — those texts
- `frontend/src/features/settings/ui/DeleteAccountSection.outcomes.test.tsx` — literal sign-in test removed

## After the owner's answers (run 5)

Merge of `origin/main` (HEL-517, V181): no conflict; its files are not listed here.

- `backend/src/main/scala/com/helio/services/auth/FailedSignIn.scala` — reason codes and metadata of failed sign-in rows
- `backend/src/main/scala/com/helio/services/auth/AuthService.scala` — no address in `auth.login.failed`
- `backend/src/main/scala/com/helio/services/auth/LoginThrottle.scala` — `auth.lockout` holds reason and account id
- `backend/src/main/scala/com/helio/services/auth/MfaService.scala` — passes reason and account to the throttle
- `backend/src/main/scala/com/helio/services/account/AccountDeletionRequestService.scala` — the same
- `backend/src/test/scala/com/helio/testsupport/AuditRowAssertions.scala` — whole stored rows hold nothing of an address
- `backend/src/test/scala/com/helio/api/routes/auth/LoginLockoutAuditSpec.scala` — password, MFA and lockout cases
- `backend/src/test/scala/com/helio/api/routes/auth/GoogleOAuthRefusalRoutesSpec.scala` — refused Google sign-in
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationSpec.scala` — row found by account id
- `backend/src/test/scala/com/helio/api/account/AccountDeletionAccessSpec.scala` — lockout from the confirmation
- `backend/src/test/scala/com/helio/api/account/AccountDeletionSeeds.scala` — an inbox entry
- `backend/src/test/scala/com/helio/api/account/AccountDeletionOtherUsersSpec.scala` — inbox entries of the staying user
- `frontend/src/features/settings/ui/DeleteAccountConsequences.tsx` — "Kept" text
- `frontend/src/features/settings/ui/DeleteAccountSection.test.tsx` — that text
- `docs/user-reference-inventory.md` — typed addresses only in earlier rows
- `openspec/changes/account-export-and-deletion/removed-tests.json` — three reworded sign-in tests and what catches their faults now

## After the final review (run 7)

- `backend/src/main/scala/com/helio/infrastructure/persistence/account/AccountDeletionRequestRepository.scala` — random replacement address
- `backend/src/main/scala/com/helio/services/account/AccountDeletionRequestService.scala` — charge given back on a server failure
- `backend/src/main/scala/com/helio/services/sources/StoredObjectDeletionService.scala` — failure log names the queue row
- `backend/src/test/scala/com/helio/services/sources/StoredObjectDeletionServiceSpec.scala` — that log line
- `backend/src/test/scala/com/helio/api/account/AccountDeletionAccessSpec.scala` — taken address, failing request
- `backend/src/test/scala/com/helio/api/account/AccountDeletionOtherUsersSpec.scala` — own-result panel on another's dashboard goes
- `backend/src/test/scala/com/helio/api/account/AccountDeletionRaceSpec.scala` — simulated request uses a random address
- `frontend/privacy.html` — sections 5, 6 and 7, in the wording the owner approved
- `frontend/src/landing/legalHtml.test.ts` — both legal texts
- `frontend/src/features/settings/ui/DeleteAccountConsequences.tsx` — "Other people" sentence
- `frontend/src/features/settings/ui/DeleteAccountSection.test.tsx` — that sentence
- `frontend/src/features/settings/ui/DeleteAccountDialog.tsx` — class on the error line
- `frontend/src/features/settings/ui/DeleteAccountSection.css` — room under the error line

## The legal texts and the check of every statement (run 8)

- `frontend/privacy.html` — section 6, last sentence: what does not stay
- `frontend/terms.html` — section 9: people delete the account themselves
- `frontend/src/landing/legalHtml.test.ts` — both texts, the link and the two dates
- `openspec/changes/account-export-and-deletion/texts.md` — the approved wording
- `openspec/changes/account-export-and-deletion/evidence/statements.md` — every statement against the code

## The texts after the statement check (run 9)

- `frontend/src/features/settings/ui/DeleteAccountConsequences.tsx` — the new wording and the line about a copy of the data
- `frontend/src/features/settings/ui/useAccountDeletion.ts` — its own message when no answer came back
- `frontend/src/features/settings/ui/DeleteAccountSection.test.tsx` — the wording
- `frontend/src/features/settings/ui/DeleteAccountSection.outcomes.test.tsx` — answer or no answer
- `frontend/src/features/settings/ui/DeleteAccountSection.lostAnswer.test.tsx` — the real client and its 401 handling
- `frontend/privacy.html`, `frontend/src/landing/legalHtml.test.ts` — sections 6 and 7
- `openspec/changes/account-export-and-deletion/specs/account-deletion/spec.md`, `texts.md`, `tasks.md` — the same rules and words

## No answer from behind the hosting (run 10)

- `frontend/src/features/settings/ui/useAccountDeletion.ts` — a 502 or 504 counts as no answer
- `frontend/src/features/settings/ui/DeleteAccountSection.outcomes.test.tsx` — 502, 503 and 504
