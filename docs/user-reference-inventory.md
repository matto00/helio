# User-reference inventory

Every column that references a user, what happens to it when the user row is deleted, and what a `DELETE FROM users`
now reaches. Written for HEL-1347 (V119 bound `data_sources` and `image_uploads` to their owner). The application deletes
a user only through account deletion (HEL-562, next section); the later sections describe the database's own behaviour.

## What account deletion does (HEL-562)

The request (`POST /api/account/deletion`) ends all access in one transaction and blanks the user row; a job
(`AccountDeletionService`, on the scheduler tick, first due 10 minutes later) deletes in this order:

| Step                      | What happens                                                                                                                                                                                                             |
| ------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| request                   | sessions, access tokens and connected apps, sign-in challenges, email links, webhook tokens and signing secrets, share links, provider sign-in states, schedules, sharing grants in both directions, the lockout counter |
| `providers`               | Google Sheets and Twitch: Helio's copy of the token first, then one revoke call                                                                                                                                          |
| `hand-over`               | panels and Outputs the user made in another user's dashboard or pipeline get that owner                                                                                                                                  |
| `old-settings`            | `hel1387_*`, `hel1410_*` and `hel904_*` rows of the user's Outputs and panels                                                                                                                                            |
| `dashboards`, `pipelines` | one at a time, as the user; a pipeline takes its saved rows                                                                                                                                                              |
| `sources`                 | another user's pipeline on such a source gets an empty placeholder source "Removed source" of their own; then the source                                                                                                 |
| `connectors`              | connectors, then every credential left                                                                                                                                                                                   |
| `rest`                    | alerts, image uploads, conversations and transcripts, patch-set records, usage, invite codes                                                                                                                             |
| `user`                    | the user row and what cascades from it, with the audit entry                                                                                                                                                             |

Files go through the deletion queue only, once at the delete and once more a day later (`owner_gone`).

**What may still hold an id, a name or a value of the deleted user** (all in rows another user owns, or the audit log):

- `audit_events`: the user id and ids of what they had; in rows from before this change, addresses typed at failed
  sign-ins (new rows hold a reason and the account id only).
- Others' panels, dashboards, Outputs and pipeline steps: what the user made or wrote there, its ids and names, and ids
  of deleted sources and images (including every id column that points at those things).
- Others' `dataset_rows`: what the user entered or uploaded in their forms, and rows and file keys an upsert step copied.
  A file that such a row names is kept until that row is deleted.
- Others' saved results (`node_snapshots`, histories, insights, `binary_refs`, `alert_events.value`), run records and
  inferred schemas: results computed from the user's source.
- Others' undo records (`patch_set_applications.edits`, which may hold the user id), assistant records, conversations,
  memory, alert rules and token scopes.
- `hel1387_*`, `hel1410_*`, `hel904_*` rows whose Output or panel was already gone.

## Foreign keys referencing users

One row per foreign key whose target is `users(id)`. This table is parsed by `V119OwnerFkMigrationSpec`, which compares
it to the foreign keys of a fully migrated database, so it goes red when this list drifts from the schema. Keep the
three columns and the `| Table | Column | ON DELETE |` header exactly.

| Table                          | Column                 | ON DELETE |
| ------------------------------ | ---------------------- | --------- |
| `agent_memory`                 | `owner_id`             | CASCADE   |
| `account_deletions`            | `user_id`              | CASCADE   |
| `agent_preferences`            | `user_id`              | CASCADE   |
| `alert_events`                 | `owner_id`             | NO ACTION |
| `alert_inbox_entries`          | `owner_id`             | CASCADE   |
| `alert_rules`                  | `owner_id`             | NO ACTION |
| `api_tokens`                   | `user_id`              | CASCADE   |
| `assistant_conversations`      | `owner_id`             | NO ACTION |
| `assistant_daily_usage`        | `user_id`              | NO ACTION |
| `assistant_proposal_outcomes`  | `owner_id`             | CASCADE   |
| `authoring_conversations`      | `owner_id`             | NO ACTION |
| `connector_completion_tokens`  | `user_id`              | CASCADE   |
| `connector_credentials`        | `user_id`              | CASCADE   |
| `connectors`                   | `owner_id`             | CASCADE   |
| `dashboard_folder_assignments` | `owner_id`             | CASCADE   |
| `dashboard_folders`            | `owner_id`             | CASCADE   |
| `dashboards`                   | `owner_id`             | NO ACTION |
| `data_sources`                 | `owner_id`             | CASCADE   |
| `dataset_rows`                 | `submit_user_id`       | SET NULL  |
| `email_link_tokens`            | `user_id`              | CASCADE   |
| `google_sheets_grant_states`   | `user_id`              | CASCADE   |
| `google_sheets_grants`         | `user_id`              | CASCADE   |
| `twitch_grant_states`          | `user_id`              | CASCADE   |
| `twitch_grants`                | `user_id`              | CASCADE   |
| `connector_oauth_states`       | `user_id`              | CASCADE   |
| `connector_oauth_grants`       | `user_id`              | CASCADE   |
| `image_uploads`                | `owner_id`             | CASCADE   |
| `invite_codes`                 | `user_id`              | NO ACTION |
| `mcp_refresh_families`         | `user_id`              | CASCADE   |
| `mfa_backup_codes`             | `user_id`              | CASCADE   |
| `mfa_login_challenges`         | `user_id`              | CASCADE   |
| `outputs`                      | `owner_id`             | NO ACTION |
| `panels`                       | `owner_id`             | NO ACTION |
| `patch_set_applications`       | `owner_id`             | NO ACTION |
| `patch_set_applied_proposals`  | `owner_id`             | CASCADE   |
| `pipeline_auto_run_debounce`   | `triggered_by_user_id` | SET NULL  |
| `pipeline_run_rate_window`     | `user_id`              | CASCADE   |
| `pipeline_runs`                | `triggered_by_user_id` | SET NULL  |
| `pipelines`                    | `owner_id`             | NO ACTION |
| `product_events`               | `user_id`              | CASCADE   |
| `resource_folder_assignments`  | `owner_id`             | CASCADE   |
| `resource_folders`             | `owner_id`             | CASCADE   |
| `resource_permissions`         | `grantee_id`           | CASCADE   |
| `share_tokens`                 | `user_id`              | CASCADE   |
| `user_dashboard_zoom`          | `user_id`              | CASCADE   |
| `user_mfa`                     | `user_id`              | CASCADE   |
| `user_sessions`                | `user_id`              | CASCADE   |

`NO ACTION` blocks the whole `DELETE FROM users` statement (SQLSTATE `23503`) while any referencing row exists.
`CASCADE` deletes the referencing rows with the user.
`SET NULL` keeps the referencing row and clears the column (`pipeline_runs.triggered_by_user_id`: a run stays in the owner's history with its trigger user cleared; `pipeline_auto_run_debounce.triggered_by_user_id`: a pending auto-run stays armed with its last-writer user cleared, and its run then records the pipeline owner as the trigger; `dataset_rows.submit_user_id`: a keyed submit's row stays in the dataset with its submitter cleared, and that key can then only answer a conflict).

## Indirect and non-FK user references

| Column                                                      | Reference                                         | Behaviour on user delete                                                                                                                                                                                 |
| ----------------------------------------------------------- | ------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `mcp_refresh_families.api_token_id`                         | `api_tokens(id)`, `ON DELETE CASCADE`             | Revoking a connector PAT (or the refresh-reuse path, which deletes it) deletes every refresh family it backs.                                                                                            |
| `pipeline_runs.triggered_by_token_id`                       | `api_tokens(id)`, `ON DELETE SET NULL`            | The user's tokens cascade away; the run keeps its row with the token id cleared.                                                                                                                         |
| `alert_inbox_entries.alert_event_id`                        | `alert_events(id)`, `ON DELETE CASCADE`           | The inbox entry goes with its alert event, and with the user directly (HEL-517). Nothing alert-inbox-specific is needed for account deletion (HEL-562).                                                  |
| `connectors.credential_id`                                  | `connector_credentials(id)`, `ON DELETE RESTRICT` | Both `connectors` and `connector_credentials` cascade from `users`. RESTRICT is checked immediately rather than at end of statement, so the outcome depends on which RI trigger fires first (see below). |
| `google_sheets_grants.refresh_credential_id`                | `connector_credentials(id)`, `ON DELETE CASCADE`  | The grant goes with its refresh credential, and with the user directly (HEL-492); `access_credential_id` is `ON DELETE SET NULL`.                                                                        |
| `twitch_grants.refresh_credential_id`                       | `connector_credentials(id)`, `ON DELETE SET NULL` | As `access_credential_id` (HEL-2257). The grant row goes with the user directly; nothing Twitch-specific is needed for account deletion (HEL-562).                                                       |
| `connector_oauth_grants.refresh_credential_id`              | `connector_credentials(id)`, `ON DELETE SET NULL` | As `access_credential_id` (HEL-2275). The grant row goes with its Connector and with the user directly.                                                                                                  |
| `webhook_signing_secrets.credential_id`                     | `connector_credentials(id)`, `ON DELETE CASCADE`  | The link goes with its secret, and with its source. The application deletes the credential before a source row goes (HEL-2271).                                                                          |
| `audit_events.actor_user_id`, `audit_events.actor_token_id` | none (V91)                                        | Rows are kept. See "Permanent audit residue".                                                                                                                                                            |
| `dashboards.created_by`, `panels.created_by`                | none, TEXT provenance                             | Left as-is.                                                                                                                                                                                              |
| `connectors.completed_by`                                   | none, TEXT principal (V103)                       | Left as-is.                                                                                                                                                                                              |

## What deleting a user now reaches

Since V119 (HEL-1347), `DELETE FROM users` cascades into `data_sources` (and from there `dataset_rows`,
`webhook_payloads`, `webhook_ingest_tokens` (V170, HEL-604: neither names a user), `source_row_state` (V172, HEL-606: names no user),
`webhook_signing_secrets` (V173, HEL-2271: names no user; its `credential_id` cascades from `connector_credentials`, which cascades from
`users`), `source_delivery_ids` (V176, HEL-609: names no user) and `pipeline_roots`) and `image_uploads`. A `pipeline_roots` delete cascades further: `pipeline_steps`, `outputs` and
`binary_refs` (all via `root_id`), and from `outputs` to `panels`, `alert_rules`, `alert_events` and
`output_snapshot_history`. Only a lane's first step carries `root_id`; later steps hang off it through
`pipeline_steps.parent_step_id`, which is `NO ACTION`.

Each outcome below is pinned by `V119OwnerFkMigrationSpec` with an explicit lane length.

- **Blocked, nothing deleted:** a user who owns a dashboard, panel, pipeline, output, alert rule or event,
  conversation, patch-set, invite code or daily-usage row (all `NO ACTION`).
- **Blocked, nothing deleted:** a cascade that would remove a pipeline's last root. For a one-step lane the V99 zero-root
  trigger raises (`P0001`); for a lane of two or more steps the `parent_step_id` foreign key fails first (`23503`).
  Which error surfaces depends on RI trigger order, so treat "rejected, nothing deleted" as the guarantee, not the code.
- **Blocked, nothing deleted:** a cascade into a root whose lane has two or more steps (`23503`), even when the
  pipeline has another root.
- **Silently reached (the cost of the CASCADE ruling):** if the deleted user's source is one of several roots of a
  pipeline owned by someone else, and that root's lane has at most one step, the root, its step, its Outputs, their
  alerts and history, and the dashboard panels bound to those Outputs are deleted from the other user's workspace; the
  pipeline and its other roots survive and the V99 trigger does not fire. This is an ordinary case: an editor of a
  pipeline can add a root on their OWN source through the API. Account deletion repoints such roots first.
- **Dangling (not foreign keys):** another user's step `secondaryInput` or `upsertsource` target and form panel
  `dataSourceId` naming a deleted source, an image panel's `image_url` naming a deleted upload, and TEXT ids left
  in snapshot and history rows.
- **A user with a connector and its credential:** observed on a freshly migrated database, the delete succeeds and
  removes both. This is order-dependent behaviour of the RESTRICT check inside one cascade, not a guarantee; do not
  build on it without re-measuring.
- **Storage blobs (HEL-1434):** the objects (GCS or local files) behind deleted image uploads and csv/text/pdf/image
  sources are removed after the delete commits, by any path including this cascade: V128's row triggers queue each
  deleted row's key and the scheduler tick drains the queue. Objects orphaned BEFORE that (V119's cleanup, earlier
  deletes) are not removed; the read-only measurement and the owner's procedure are in
  `openspec/changes/archive/2026-10-12-delete-blobs-with-rows/measurements.md`. Known gaps: `TRUNCATE` fires no row trigger.
  Conversation transcripts live at `assistant-conversations/<userId>/<conversationId>.json`: the local backend now
  removes the per-user folder when its last transcript is drained (HEL-1802; GCS has no directories), and the e2e
  throwaway-user teardown removes the exact folder after the delete commits. Folders left by earlier deletes are
  listed by `node scripts/prune-orphan-conversation-folders.mjs --uploads-root <abs> --database-url <url> [...]`
  (pass every database whose users may own one; a dry run unless `--delete`). Production has no account deletion.

These are follow-ups for HEL-562's account-deletion design. V119 itself never reaches any of this on deploy: its guard
aborts, before deleting anything, if a data source it would delete is still referenced.

## Permanent audit residue

`audit_events` is append-only (HEL-471): a trigger rejects `DELETE`, `UPDATE` and `TRUNCATE` on it, for every role
(the triggers fire regardless of session_replication_role). Its `actor_user_id` and `actor_token_id` are plain
columns with no foreign key, and rows about a user (`resource_type = 'User'`, `resource_id` = the user id) carry
the id as text. So when a user is deleted, their audit rows remain forever. This is intended: the audit trail must
outlive the actor. For test users it is permanent residue that cannot be cleaned up; do not try to delete it, and do not
count it as an orphan.
