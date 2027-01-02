## Context

Checked on `000886961`, on a migrated database: 45 foreign keys to `users`, 11 of them `NO ACTION`. Production runs the app pool as the table owner without BYPASSRLS
(FORCE RLS), and the privileged pool as `helio_privileged` (BYPASSRLS, may delete from `users`; only INSERT and SELECT on `audit_events`). A password reset already ends all
access of an account in one transaction under the `users` row lock (`EmailLinkTokenRepository.consumeResetPassword`), and every writer of a session or token waits for that lock.

Ownership is mixed inside shared things: `panels.owner_id` and `outputs.owner_id` are the CREATOR, so an editor owns rows on someone else's dashboard or pipeline.

## Goals / Non-Goals

**Goals:** `ticket.md`, "Done when (this change)". **Non-Goals:** see the proposal.

## Decisions

**D1. Two phases.** The REQUEST (one transaction, seconds at most) ends all access and records a job. The JOB (background) starts 10 minutes later and deletes. By then nearly every request in flight has ended, and what it created is there to be found. Nothing depends on that: an assistant turn can go on after its timeout, so the foreign keys stop new rows (D10) and the second file pass catches a late write (D13).

**D2. V182.** `users.deletion_requested_at timestamptz` (nullable) is the mark every session writer can read: `users` has no RLS, while the job table does. New table
`account_deletions(id uuid PK default gen_random_uuid(), user_id uuid UNIQUE NOT NULL REFERENCES users ON DELETE CASCADE, requested_at, attempts int, not_before, lease_id uuid, lease_until, last_step text)`, and a column
`stored_object_deletions.owner_gone boolean NOT NULL DEFAULT false` (D13);
`account_deletions` has RLS enabled and forced with a deny-all policy (as `email_link_tokens`), is granted to `helio_privileged` and used on the privileged pool only. The job row goes with the user row. No data DML.
V182 is checked against `origin/main` before use and before the merge (V181 belongs to HEL-517).

**D3. The request**, privileged pool, one transaction, in this order:
1. `users` row `FOR UPDATE` (the lock a password reset takes). For an owner-tier account first ALL owner rows `FOR UPDATE` in id order, with the tier read again under the lock; if no other owner without `deletion_requested_at` exists: refused, nothing changes.
2. Re-check under the lock: the password hash is the one that was verified (or still none), the calling session still exists, whether a second factor is on is unchanged, no deletion was requested yet.
3. Insert the job. Append the audit event `account.deletion.request` (actor and resource id = the user id, metadata `{}`).
4. Delete: sessions, access tokens (their cascade ends connected apps, `mcp_refresh_families`), second-factor challenges, email links, webhook ingest tokens and signing secrets (the reset's own actions),
   share links, connector completion tokens, all open provider sign-in states, schedules and waiting auto-runs of the user's OWN pipelines, sharing grants ON the user's dashboards and pipelines (by resource id; the table has no foreign key for it; public grants among them) and grants TO the user, and the `login_attempts` row of the address.
5. Blank the row: `email = 'deleted-<fresh random uuid>@deleted.invalid'` (random, because anyone could register an address made from the user id first and so block the deletion), password, Google id, name, picture, `preferences` and verification time `NULL`, tier `free`, and `deletion_requested_at = now()`.

Nothing later needs a blanked value: provider revocation reads the grant tables and encrypted credentials by user id, conversation files are named by user id and queued from their own rows, audit entries hold the id. `.invalid` can never receive mail.

**D4. Nobody can sign in or open access afterwards.** Password sign-in finds no address and no hash; a token, webhook token or signing secret needs a live session, re-read under the user lock. Writers without such a check could still commit just after the request. They all go through ONE helper: `FOR KEY SHARE` on the user row, then in a SECOND statement (fresh snapshot after
the wait) the write only when `deletion_requested_at IS NULL`, else an ordinary refusal and nothing written. Writers: `UserRepository.createSession` (Google), `MfaRepository.createChallenge` (Google with a second factor), `exchangeChallengeForSession`, `ShareTokenRepository.insert`, `ResourcePermissionRepository.insert`, `ConnectorCompletionTokenRepository.mintSupersedingPrior` (a connector completion link) and `EmailLinkTokenRepository.issue` (no link, no mail to the blanked address).
The grant insert checks the GRANTER and the GRANTEE, locked in id order: another user could otherwise still share something WITH the closing account. Their answer is the one for an unknown user, so it does not tell them about the deletion.
`updateReturningGoogleUser` (picture, tier, verification time) updates only where `deletion_requested_at IS NULL`. Each has a race test. Should a grant still be found by the job, it goes with its dashboard or pipeline, by id.

**D5. The address is free at once.** Keeping it blocked would mean keeping it. A new account gets nothing of the old one: invites, grants, tokens and folders refer to user ids, never to an address; the lockout counter is removed (D3.4); the Google id is cleared, so Google sign-in creates a fresh account.

**D6. Confirmation.** `POST /api/account/deletion` with `{password?, code?}`; `GET /api/account/deletion` answers what is needed: `{passwordRequired, codeRequired, recentSignInRequired, recentSignIn, blocked}` (`blocked`: `null` or `"last_owner"`), session only as well.
- Session only: a token is refused with 403 before the body is read (as `MfaService.requireSession`). The CSRF header is required by the tree for a request with the cookie.
- Account with a password: the password, checked through the existing `LoginThrottle.admit` and `AuthService.verifyPassword`, over-long passwords included. Wrong: 403 with code `CONFIRMATION_FAILED` (never 401: the web client's interceptor signs the user out on any 401), the charge stands, and the sign-in lockout (429 with `Retry-After`) applies here too.
- Account without a password: the calling session must be at most 10 minutes old (`user_sessions.created_at`), so the user signs in with Google again. Otherwise 403 with code `RECENT_SIGN_IN_REQUIRED`.
- Second factor on: a current code or unused backup code as well, through `MfaService`'s own check and under the same admitted attempt; a wrong one counts as a failed attempt. Password and code are judged together and the answer does not say which was wrong.
- The last owner: 409 `LAST_OWNER`, checked before a backup code is used up, and again in D3.1. A failure on the server gives the charge back. Success clears the throttle and answers 202 with the session cookie removed. A second POST cannot happen (the session is gone).

**D7. The job.** `AccountDeletionService.runPass` runs on the scheduler tick (started, not awaited, its failure never reaches the tick, like the stored-object drain). It claims one due job with `FOR UPDATE SKIP LOCKED` (the one that has waited longest: due since, or its lease ran out, so jobs that hang for good are not claimed ahead of newer ones for ever), counts the attempt AT THE CLAIM (a job that kills its process is counted too), sets a 10 minute lease with a fresh `lease_id`,
and renews it before every step and every item of a step; a lost lease stops this worker. Every step is a set of short transactions that can be repeated, each deleting "what is still there", so a stop anywhere, or two workers by accident, is harmless. Order:

| Step | What | Pool |
| --- | --- | --- |
| `providers` | `GoogleSheetsGrantService.disconnect`, `TwitchGrantService.disconnect`: Helio's copy goes first, then ONE bounded revoke call. An outage or error is logged without the token and never blocks. Connector sign-ins have no revoke call today, so none here. | app, as the user |
| `hand-over` | first delete grants TO the user again, in every attempt; then D8 | privileged |
| `old-settings` | rows of `hel1387_dropped_output_config_keys`, `hel1410_migrated_output_formats`, `hel904_dropped_field_mapping_slots` for Outputs of the user's pipelines and panels of the user's dashboards (they keep parts of settings by id, without a foreign key) | privileged |
| `schedules` | schedules and auto-runs again, for one made in the window | app, as the user |
| `dashboards` | one at a time: `PanelRowLocks`, sharing grants by id, the row (panels, zoom, links, filing cascade) | app, as the user |
| `pipelines` | one at a time: the existing `PipelineRepository.delete` (`PanelRowLocks`, then `PipelineDeletion`, which takes the saved rows), sharing grants by id | app, as the user |
| `sources` | D9 for roots of other users, then the existing `DataSourceRepository.delete` (signing secret, encrypted key), pool eviction | privileged, then app |
| `connectors` | the existing `ConnectorRepository.delete` (sign-in grants, credential), then every credential left | app, as the user |
| `rest` | alert events and rules, image uploads, conversations, authoring conversations, patch-set records, daily usage, invite codes; transcripts without a row, listed under `assistant-conversations/<user id>/`, are queued | app, as the user; queue: privileged |
| `user` | D10 | privileged |

"As the user" means `withUserContext(userId)` AND an explicit owner predicate. RLS is the second guard, and only because no grant TO the user exists: the request removes them, the grant insert refuses new ones (D4), and every attempt removes them again in `hand-over`, before the first step that deletes rows as the user (`providers` touches only the user's own grant tables). That matters because the policies on saved rows, history and insights admit any grantee, viewers included, for DELETE. Every privileged statement names the user id explicitly and carries the comment `DbContext` asks for. The lock order is that of `PipelineDefinitionLocks`.

**D8. What the user made inside other people's things is handed over**, before anything is deleted: panels on a dashboard of another user get that dashboard's owner as `owner_id`, and `created_by` of a panel or dashboard that stays is replaced by its owner wherever its own value is the user's id; Outputs on a pipeline of another user get that pipeline's owner. They were already part of that user's dashboard or
pipeline, which that user can read, edit and delete today, so nothing new becomes readable: an Output shows the OTHER user's pipeline, and the config of a panel holds ids, never rows or credentials. A handed-over panel that shows an Output of the deleted user goes with that Output in step `pipelines` (D11); one that names a deleted image or dataset
shows the existing "missing" state (D9a). `dataset_rows.submit_user_id` and `triggered_by_user_id` in others' rows are cleared by their foreign keys.

**D9. Another user's pipeline with a root on the deleted user's source.** This is an ordinary case: an editor of A's pipeline can add a root on THEIR OWN source today (`PipelineRootWrites.addRoot`, `DraftSaveService`); the inventory is wrong about it and is corrected. Deleting the source would cascade into A's steps, Outputs, alerts and panels. So, per source and per such owner, in one transaction (source row, panels and dashboards, rooted pipelines locked in the protocol's order), and only while such a root still exists after those locks:
insert a source owned by A and point A's roots at it. It is a `csv` source named `Removed source`, no schema, with the key `removed-source/<its id>.csv`, which never exists. It holds nothing of U: no name, config, schema, rows or credential.
A sees one more source "Removed source" in their list and can delete it once no pipeline uses it. Their next run FAILS at reading it, like any source whose file is missing, and a failed run keeps the saved rows, so their panels keep showing the last result (an empty dataset would have replaced them with nothing). Both facts are tests.

The source's own delete is a second transaction: under the source row lock it fails (and the attempt is retried) when a root of another owner is on the source again, so the cascade can never reach their pipeline.

**D9a. Other uses by id are left as they are**: a join, union or lookup step's second input and an `upsertsource` target in A's pipeline (an editor can point a second input at their own source too; an upsert target must be the pipeline owner's today, so that one is old data only), a form panel's `dataSourceId`, an image panel's `image_url`. Changing them would change A's work. A run that needs the source fails with the existing "not found" answer and keeps the saved rows; a form or image panel shows its existing missing state.

**D10. The last transaction** (privileged): lock the user row, refuse while the user still owns any `data_sources` row (its foreign key cascades and would reach others' pipelines), delete it with everything that still cascades, append the audit event `account.deletion.complete` (same shape as in D3.3). Both commit or neither. Something created meanwhile by a request or run that was in flight makes the delete fail on a `NO ACTION` key (23503):
the attempt counts as failed and the whole list runs again after a minute and finds it. A run in progress needs no stop: its snapshot write takes `FOR KEY SHARE` on the pipeline, so it is either finished before the delete or finds no pipeline.

**D11. One place for the open ruling.** What happens to another user's panel that shows an Output of the deleted user is one function (`OtherUsersPanels`, called at the start of each pipeline's transaction). Today: nothing, so the cascade removes the panel and V122 its layout item, exactly as a pipeline delete does now.
It covers every panel on a dashboard that is not U's and shows any Output of U's pipelines, an Output that A made there included, and the alert rules of others on those Outputs. What others made INSIDE U's own containers (A's panel on U's dashboard, A's Output on U's pipeline) goes with the container, the mirror of D8, and is not part of the switch.

**D12. Retries and being noticed.** A failed attempt stores `last_step`, and waits 1 minute doubled per attempt, at most 6 hours, without an attempt limit. Every failure logs job id (`account_deletions.id`, not the user id), step, attempt, exception class, SQLSTATE and constraint name, never a message or value: `warn` for the first two, `error` from the third. A claim that finds 2 or more attempts behind it logs the same `error`, so a job that kills its process is seen too.
At most 3 jobs run at a time per process, and one is claimed per tick; a job that has not renewed its lease for the lease time no longer counts toward the 3, so one that hangs for good holds back no other (its later writes stop at the next lease check). Any pass that sees a job older than 24 hours logs one `error` with job id, step and age, at most once an hour per process. So a stuck job shows as an error within minutes and again every hour, 29 days before the limit.

**D13. Files.** Only the existing queue and drain delete files; the row triggers stay as they are. Two gaps are closed with the new column `owner_gone`. Before each file-bearing row goes (image upload, file source, dataset with uploaded files, conversation) the job queues its keys once more with `owner_gone = true` and `not_before` = now + 24 h (repeating replaces the earlier such row).
- A run that was already going can write a file again at a known key after the first delete (an image source read from a URL). The second pass, a day later, removes it. A late assistant turn that writes its transcript again is caught in the same way; a transcript without a row is queued like this as well, plus once for now; its later time is not moved by further attempts.
- A's saved rows can name U's file (an image source's `storageKey`, a dataset's `form-uploads/`). The drain defers such a key for ever today. For an `owner_gone` row a copy in a DERIVED table does not hold the file: it is deleted, and all queue rows of that key with it. A's saved row then shows the existing missing state. An AUTHORITATIVE holder still wins: a row in A's own dataset that holds the file keeps it, because that row is A's and queues the key itself when it goes. This is the one case in which a file the user uploaded stays.

Until the drains have run, the queue holds transcript keys with the user id in them (at most a day after the job).

**D14. Page** (`texts.md` holds the wording). A `SettingsSection` "Delete account" at the end of Settings, one danger button that opens a `Modal` with the consequences, the needed fields, and a solid danger confirm button. Without a recent sign-in, it offers "Sign in with Google again", using `useGoogleSignIn("/settings#delete-account")`. Blocked (last owner): the reason instead of the button.
After success the client clears its state as a sign-out does, and lands on the sign-in page with a notice. Errors: wrong proof, lockout with its wait, network.

**D15. Coverage test** (`AccountDeletionCoverageSpec`), on a schema migrated by a non-superuser owner, app pool as that role, privileged pool as `helio_privileged`:
- From `pg_constraint` it computes every table that reaches `users` through foreign keys, plus the tables without one that hold user data (`node_snapshots`, `login_attempts`, `stored_object_deletions`, `audit_events`, the three of step `old-settings`). Every public table must be either in the seed map or in a short list "holds no user data" with a reason. A new table in neither fails the test with its name. A seed that leaves its table empty for the user fails it too.
- After the deletion and the drains (clock moved past D13's second one) it searches the text of every row of every public table for the user's id and for each id, name and file key the seeds made. Only the leftovers of D16 may match, each seeded, each matched by table AND column. A's pipelines run once before and once after the deletion, and the search comes after the second run. The file store holds none of the user's files except the one that A's own dataset row names (seeded; it goes when A deletes that row).
- The same run holds a second user with sharing both ways; a full dump of everything that user owns, before and after, may differ only in the ways listed in D8, D9 and D11.

**D16. What may still hold an id, a name or a value of the deleted user**, the one list for the spec, the test and the inventory. All of it is in rows that another user owns, or in the audit log.

Made from every `text`, `jsonb` and array column of the migrated schema. Except for the first and last line, "others'" means a row that another user owns.

| Where (table: columns) | What | Why |
| --- | --- | --- |
| `audit_events`: `actor_user_id`, `resource_id`, `metadata` | the user id, ids of what they had; in rows from before D17, addresses typed at failed sign-ins | ruling 3 |
| others' `panels`: all text and JSON columns; others' `dashboards`: `name`, `layout`, `appearance`; others' `outputs`: `id`, `name`, `config`, `schema`, `tag`; others' `pipeline_steps`: `id`, `config`; and the id columns that point at these (`submit_panel_id`, `target_output_id`, `output_id`, `node_step_id`, `root_id`, `parent_step_id`) | what the user made or wrote inside other people's things, its ids and names; ids of deleted sources and images | handed over (D8); D9a |
| others' `dataset_rows`: `data`, and the FILE under `form-uploads/` that it names | what the user entered or uploaded in other people's forms; rows and file keys an upsert step copied | the dataset is theirs (D8, D13) |
| others' `node_snapshots.data`, `node_payload_history.rows`, `output_snapshot_history.summary`, `output_insights`: `markdown`, `citations`; `binary_refs`: `storage_key`, `filename`, `field_name`; `alert_events.value` | results computed from the user's source, file keys included (the file itself goes) | their saved results |
| others' `pipeline_runs`: `error_log`, `truncated_reads`; `pipeline_run_assertions`: `field`, `observed`, `message`; `pipelines.last_source_schema`; `data_sources`: `inferred_schema`, `dataset_schema` | id and name of the user's source in run messages, also of runs AFTER the deletion (`DataSource not found for join: <id>`); column names | their run history |
| others' `patch_set_applications.edits` | ids, the user id included, and settings of things they had edited there | their undo record |
| others' `assistant_proposal_outcomes`: `links`, `notes`, `reason`; `authoring_conversations`: all JSON columns; `assistant_conversations.title` and its transcript file; `agent_memory.content`; `alert_rules`: `name`, `metric`, `condition`; `api_tokens.scoped_pipeline_ids` | what they wrote, asked or chose about things shared with them | their work |
| `hel1387_dropped_output_config_keys`, `hel1410_migrated_output_formats`, `hel904_dropped_field_mapping_slots`: all | rows whose Output or panel was already gone before | cannot be attributed to anyone |

The USER id in a row that stays is allowed in `audit_events` and `patch_set_applications.edits` only.

**D17. Failed sign-ins without the address** (owner, 2027-01-01). Writers: `AuthService.auditFailedLogin`, the Google refusal in `completeOAuth`, `LoginThrottle`'s `auth.lockout`. New metadata: `reason`, a fixed code (`wrong_password`, `no_password`, `unknown_address`, `wrong_code`, `confirmation_failed` for the deletion dialog, `not_completed` when the proof was right but no session could be made, or the Google refusal code; a lockout row has the reason of the attempt that caused it), and `userId` when the address belongs to an account and the code path already knows it. The second-factor failure row, which already held `userId`, has the reason as well (`wrong_code`). A refused Google sign-in holds the reason only.
Nothing derived from the address goes in, a hash included: anyone with a list of addresses can undo an unkeyed hash, and `login_attempts` keeps its own short-lived one. What remains for tracing: time, account, reason, how many, and the masked address in the log line of a lockout.
Nothing reads the field: the audit page shows only rows with the reader as actor, and these have none; lockout counts `login_attempts`, rate limits count in memory or by network address. No extra lookup and no change in timing between a known and an unknown address. Existing rows are not touched.

## Risks / Trade-offs

- [A process stop between removing Helio's copy of a grant and the revoke call] -> the provider is never asked, as when disconnecting today. The page says the user can check at the provider.
- [Older audit rows of failed sign-ins hold an address] -> ruling 3: HEL-2021 clears them; the page says so without a date.
- [A provider cannot be reached at the one revoke call] -> Helio's copy of the token is gone all the same; the same as disconnecting today. The page tells the user where to end it themselves.
- [An older revision during a rolling deploy does not know `deletion_requested_at`] -> it finds no address, hash or Google id either; only the D4 race stays open for those minutes, and D10 removes such a session with the user.

## Migration Plan

Additive, no data DML. Rollback: the old revision ignores both; an unfinished job waits for the next revision that knows it.

## Planner Notes

Self-approved: 10 minutes for a recent sign-in; 202 and no status page (there is no account left to ask); the 10 minute start; refusing the last owner; no email about the deletion (listed as an idea); `Removed source` as the placeholder's name.
For the owner, next to ruling 2: results already saved in other people's pipelines stay (D16); a file of the deleted user disappears from other people's saved results, but stays when a row in their own dataset names it (D13); what the user entered or uploaded in other people's forms stays there (D8); what others made inside the user's own dashboards and pipelines goes with them (D11); pipelines of others that used the user's source stop updating (D9).
