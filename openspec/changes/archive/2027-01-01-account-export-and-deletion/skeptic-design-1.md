## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `000886961ba1c90a8f67a532a3a9f72e94007623` (plan files uncommitted in the worktree). `BE` below = `backend/src/main/scala/com/helio`.

### What I verified (with evidence)

- `prior-reports.sh`: `READY count=0`. No earlier report.
- Schema of `helio_hel562` (V180; 45 foreign keys to `users`, 11 `NO ACTION`) read from `pg_constraint`, `pg_policies`, `pg_trigger`, `pg_proc`: design "Context" is right. Every security definer function is owned by `helio_privileged`, which has DELETE on `users` and the user tables and only INSERT and SELECT on `audit_events`.
- D3: `EmailLinkTokenRepository.consumeResetPassword` and the guarded inserts of access tokens, webhook tokens and signing secrets take the `users` row lock and then re-read the session, so no such credential can appear after the request. `AuditEventRepository.appendAction` exists as a composable action. OK.
- D4: `createSession` (Google path) is unguarded, as the design says. `createSessionIfPasswordUnchanged` and `createChallengeIfPasswordUnchanged` are safe once the hash is NULL. Two more holes: change request 5.
- D5: no grant, invite or token table holds an address; `login_attempts` is keyed by a hash of it. OK.
- D7, D10: existing `PipelineRepository`, `DataSourceRepository` and `ConnectorRepository` deletes do what the design says; provider disconnects remove Helio's copy first and make one revoke call.
- D9 mechanics: probed in a rolled-back transaction as `helio_privileged`: insert the placeholder, repoint the root, delete the source, delete the user. All succeed; A's step, Output and saved rows survive. The same probe showed the stored-file problem in change request 3. Nothing was left behind (count afterwards 0).
- D12: a job is reported by job id and step, after 3 failures or 24 h. This meets the driver's check.
- V180 is the newest migration on this base, so V182 after V181 is plausible.

Basic shape (request transaction, leased idempotent job, existing deletes, schema-derived coverage test) is sound. The refusal is about wrong premises and contradictions that would let another user's pipeline break unannounced, leave files behind for good, or make the page untrue.

### Stated selection criterion
none stated

### Verdict: REFUTE

### Change Requests

1. **D9 rests on a false premise, and the page is untrue because of it.** D9 says "Only old or directly written data can hold a root of user A's pipeline on a source of the deleted user". An editor does this today through the product: `BE/services/pipelines/PipelineRootWrites.scala` `addRoot` admits an editor grantee and `attachRoot` checks that the source belongs to the ACTOR; `draft/DraftSaveService.scala` (`addedOwned`) does the same; `PipelineRootRepository.listPipelineIdsForDataSourceInternal` says so in words ("owned by whoever ADDED that root, an editor grantee in the general case"). `docs/user-reference-inventory.md` carries the same wrong claim. So the placeholder is an ordinary case. Required:
   - correct D9 and the inventory (task 5.1);
   - correct `texts.md`: "What you added to their dashboards and pipelines stays with them" is false for a source, and "so do panels on their dashboards that show your data" is false for A's own panels, which by D9 keep showing the last result computed from the user's data. The page must say that other people's pipelines lose the user's sources and stop updating, and that results they already saved stay with them;
   - the "explains the deletion" requirement and a jest text check must cover both facts;
   - list "rows already saved in other people's pipelines are kept" with the user-visible choices for the owner, next to ruling 2. It limits "nothing they owned is left".
   - test D9 with the root added through the API by an editor, not only with directly written rows.

2. **Sources used other than as a root are not covered.** `StepReferenceChecks.secondarySourceOwnershipF` likewise lets an editor point a join, union or lookup step in A's pipeline at the editor's OWN source, and at run time `PipelineStep.secondaryRows` fails with "DataSource not found". An `upsertsource` target and a form panel's `dataSourceId` are two more references by id. D9 speaks only of roots; D8 mentions a dataset panel in passing. State what happens to each: step secondary input, upsert target, form panel, image panel `image_url`. Leaving them unchanged, so that the next run fails and the saved rows stay, is acceptable. It must be written down, named in the spec's exceptions, covered by task 4.4 (run fails, saved rows kept), and included in the page text of request 1.

3. **D9 and D13 together keep the deleted user's file for ever.** An image source's row carries `storageKey` = the source's file (`BE/domain/engine/EngineFileParseOps.scala` `loadImageRowFromBytes`); rows of a dataset with a file column carry `form-uploads/...`. A's saved rows, history and `binary_refs` therefore name U's file. `StoredObjectDeletionRepository.classify` answers `DerivedOnly` for such a key, and `StoredObjectDeletionService.process` then defers it by an hour, without end and without counting an attempt. A's pipeline can no longer run successfully (that is the point of the placeholder), so the reference never goes away. My probe shows the state: key queued, one saved row of A still naming it, user gone. This breaks "no stored file left", and nothing logs it. Decide and write down one rule, for example: drop the file although A's saved rows name it (A then sees the existing missing state), through the existing queue, with the mechanism named; or keep it as an exception listed for the owner and stated on the page. Add a test with an image source of U as a root of A's pipeline that has run.

4. **The spec, D15 and the design contradict each other about what may remain, and D15 cannot pass as written.**
   - The spec says no row outside the audit log contains the user's id, or (scenario) the id of anything they owned. D15 searches every table for exactly those ids. But the Risks section accepts another user's `patch_set_applications.edits` holding them, D8 accepts handed-over panels naming a deleted image or dataset, and request 2 adds step configs. A seed with these cases fails the test; a seed without them hides them. Give ONE explicit list of allowed leftovers (table, column, why), use it in the spec scenario and in the test as the only allowance, and seed each entry.
   - "Other users keep what is theirs" lists the exceptions as complete, but misses: panels that A made on the deleted user's dashboards, Outputs (and their alert rules) that A made on the deleted user's pipelines, and A's panels elsewhere that show those Outputs. In all of these `owner_id` is A. They go with the cascade. Add them to the spec, to D15's allowed differences and to what the owner is told under ruling 2. State clearly whether `OtherUsersPanels` covers A's panels showing A's own Output on U's pipeline.

5. **D4 is incomplete: "One hole remains" is wrong.**
   - Google sign-in with a second factor: `MfaService.createLoginChallenge` calls the UNGUARDED `MfaRepository.createChallenge`. A sign-in that resolved the user before the request can insert a challenge after it. `user_mfa` is still there until D10, and `exchangeChallengeForSession` checks only that the challenge exists. The user gets a live session on an account that is being deleted. "If their own checks do not already cover it" leaves this to the executor's judgement; they do not cover it. Require the `deletion_requested_at` check in `exchangeChallengeForSession` and in `createChallenge`, and name this race in task 4.2.
   - `UserRepository.updateReturningGoogleUser` runs in the same window and writes picture, TIER (the old one, `owner` included) and possibly the verification time back onto the blanked row. Make its updates conditional on `deletion_requested_at IS NULL`.
   - Share links: `ShareTokenRepository.insert` and sharing-grant inserts have no session guard. Waiting for the user lock does not refuse them, so one that was in flight gives a working public link after the `202`, against the spec. Guard the share-link insert as `createIfSessionAlive` is guarded, and say what happens to a grant inserted in the window, including one left behind by id after its dashboard or pipeline is gone.

6. **"RLS itself stops a wrong predicate from reaching another owner" is not true while the deleted user still holds grants.** The policies on `node_snapshots`, `node_snapshot_versions`, `node_payload_history`, `output_insights`, `output_snapshot_history` and `binary_refs` admit any grantee, viewers included, for DELETE (`helio_can_access_pipeline`); `PipelineDeletion`'s own comment warns about it. D3.4 removes only grants ON the user's things; grants TO the user stay until D10. Delete the rows with `grantee_id` = the user in the request transaction as well (the spec already promises "every ... sharing grant of the account"), correct the sentence in D7, and keep the explicit owner predicate in every step. Task 4.4's mutation must include a source that A has shared with the deleted user.

7. **Left-over migration tables hold user content and are not mentioned.** `hel1387_dropped_output_config_keys` (`output_id`, `config_value`), `hel1410_migrated_output_formats` (`output_id`, `original_format`, `unit_written`) and `hel904_dropped_field_mapping_slots` (`panel_id`, `slot_value`) keep parts of users' Output and panel settings by id, without foreign keys. D15's list "holds no user data" invites a wrong entry for them. Say what happens: delete by the user's Output and panel ids before those rows go (`helio_privileged` can), cover them in D15, and name rows whose Output was already gone earlier as not attributable. If you prefer something else, such as dropping the tables, justify it, because D2 says "No data DML".

8. **A request or run already in progress can write a file back after it was deleted.** D10 argues only about rows. Writes that overwrite a file at a known key before touching the row, and do not clean up when the row is gone: `AssistantConversationService.appendTurn` (transcript), URL refreshes in `DataSourceRefreshOps` (the fetch can take many seconds), and an image source read from a URL during a run (`EngineSourceLoadOps`, which writes to `config.path`; A's run on U's source included). The job starts at once and the drain runs on the next tick, so the window is real for the slow fetches. Nothing queues the key again, so the file stays. Close it (for example, file-bearing rows are deleted, or their keys drained a second time, only after the longest request or run can have ended) and test it, or name it as an accepted leftover for the owner. Do not leave it unstated.

### Non-blocking notes

- D12: count the attempt when the job is CLAIMED, not when it fails. A job that kills its process is otherwise never counted and shows only after 24 h.
- D8: also clear `created_by` by its own value, not only where `owner_id` matches. It is free TEXT in `panels` and `dashboards` and old backfills may differ.
- A reset or verification email in flight could be sent to `deleted-<id>@deleted.invalid`, because `EmailLinkTokenRepository.issue` returns the current address. Refuse to issue when a deletion was requested.
- If the process stops between removing Helio's copy of a grant and the revoke call, the provider is never asked. This is as today; name it in Risks, since the page says Helio asks.
- D3.1: re-check the tier after the lock.
- D11's single place for the open ruling is good. Say in the pull request which one edit changes the behaviour.
