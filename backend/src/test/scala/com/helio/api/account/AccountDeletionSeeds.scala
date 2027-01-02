package com.helio.api.account

import java.util.UUID

/** At least one row for the deleted user (`u`) in every table that holds user data, written as the superuser. Every text id,
 *  name and file key carries `tag` (`u562`), which is what the coverage spec searches for afterwards. `a` is the other user,
 *  who shares in both directions and whose rows must survive. A second `tag` lets `ownSql` fill a STAYING user's account the
 *  same way. */
final case class AccountDeletionSeeds(u: String, a: String, tag: String = "u562") {

  val connector: String  = UUID.randomUUID().toString
  val credential: String = UUID.randomUUID().toString
  val token: String      = UUID.randomUUID().toString

  /** Files of `u` that must be gone, and the one that stays because a row in `a`'s own dataset names it. */
  val ownFiles: Seq[String] = Seq(
    "csv/u562-csv.csv", "images/u562-image.png", "images/u562-upload.png", "form-uploads/11111111-1111-1111-1111-111111111111.png",
    s"assistant-conversations/$u/u562-conv.json", s"assistant-conversations/$u/u562-orphan.json"
  )
  val keptFile: String = "form-uploads/22222222-2222-2222-2222-222222222222.png"

  private def cred(name: String): (String, String) = {
    val id = UUID.randomUUID().toString
    id -> s"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
             VALUES ('$id', '$u', 'u562-$name', 'k', ''::bytea, ''::bytea, ''::bytea, ''::bytea);"""
  }

  private def dashboard(id: String, owner: String): String =
    s"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
        VALUES ('$id', '$id name', '$owner', now(), now(), '{"background":"transparent","gridBackground":"transparent"}',
                '{"lg":[],"md":[],"sm":[],"xs":[]}', '$owner');"""

  private def panel(id: String, board: String, owner: String, kind: String, extra: (String, String)*): String =
    s"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, owner_id, kind${extra.map(", " + _._1).mkString})
        VALUES ('$id', '$board', '$id title', '$owner', now(), now(), '{}', '$owner', '$kind'${extra.map(", " + _._2).mkString});"""

  private def source(id: String, owner: String, kind: String, config: String): String =
    s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ('$id', '$id name', '$kind', '$config', '$owner', now(), now());"""

  /** A pipeline on `sourceId` with two steps and one Output made by `outputOwner`, as one transaction-safe block. */
  private def pipeline(id: String, owner: String, sourceId: String, outputOwner: String, secondStep: String): String =
    s"""INSERT INTO pipelines (id, name, owner_id) VALUES ('$id', '$id name', '$owner');
        INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('$id-root', '$id', '$sourceId', 0);
        INSERT INTO pipeline_steps (id, pipeline_id, root_id, position, op, config) VALUES ('$id-s1', '$id', '$id-root', 0, 'limit', '{"count":5}');
        INSERT INTO pipeline_steps (id, pipeline_id, parent_step_id, position, op, config) VALUES ('$id-s2', '$id', '$id-s1', 1, 'join', '$secondStep');
        INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind) VALUES ('$id-out', '$id', '$id-s2', '$outputOwner', '$id output', 'table');"""

  private def own: String = {
    val (signing, signingSql)       = cred("signing")
    val (sheets, sheetsSql)         = cred("sheets")
    val (twitch, twitchSql)         = cred("twitch")
    val (twitchAccess, accessSql)   = cred("twitch-access")
    val folder                      = UUID.randomUUID().toString
    val pipelineFolder              = UUID.randomUUID().toString
    s"""
    INSERT INTO agent_memory (id, owner_id, kind, content) VALUES ('${UUID.randomUUID()}', '$u', 'note', 'u562 memory');
    INSERT INTO agent_preferences (user_id) VALUES ('$u');
    ${dashboard("u562-dash", u)}
    ${panel("u562-panel", "u562-dash", u, "text")}
    ${panel("u562-a-on-u", "u562-dash", a, "text")}
    INSERT INTO dashboard_folders (id, owner_id, name) VALUES ('$folder', '$u', 'u562 folder');
    INSERT INTO dashboard_folder_assignments (owner_id, dashboard_id, folder_id) VALUES ('$u', 'u562-dash', '$folder');
    INSERT INTO user_dashboard_zoom (user_id, dashboard_id, zoom_level) VALUES ('$u', 'u562-dash', 1);
    INSERT INTO share_tokens (id, dashboard_id, user_id, token_hash) VALUES ('${UUID.randomUUID()}', 'u562-dash', '$u', 'u562-share');
    INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('dashboard', 'u562-dash', '$a', 'editor'), ('dashboard', 'u562-dash', NULL, 'viewer');

    ${source("u562-csv", u, "csv", """{"path":"csv/u562-csv.csv"}""")}
    ${source("u562-img", u, "image", """{"path":"images/u562-image.png"}""")}
    ${source("u562-ds", u, "dataset", "{}")}
    INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at)
      VALUES ('u562-row', 'u562-ds', 1, '{"f":{"storageKey":"form-uploads/11111111-1111-1111-1111-111111111111.png"}}', now(), now());
    ${source("u562-hook", u, "webhook", "{}")}
    INSERT INTO webhook_ingest_tokens (data_source_id, token_hash, created_at) VALUES ('u562-hook', 'u562-ingest', now());
    $signingSql
    INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at) VALUES ('u562-hook', '$signing', now());
    INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows) VALUES ('${UUID.randomUUID()}', 'u562-hook', 1, now(), 0, 0, '[]');
    INSERT INTO source_delivery_ids (data_source_id, id_hash, n) VALUES ('u562-hook', ''::bytea, 1);
    INSERT INTO source_row_state (data_source_id, shape) VALUES ('u562-hook', '{}');

    ${pipeline("u562-pl", u, "u562-csv", u, """{"secondaryInput":"u562-ds"}""")}
    INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data) VALUES ('u562-pl', 'u562-pl-s2', 0, '{"v":"u562 saved"}');
    INSERT INTO node_snapshot_versions (pipeline_id, node_step_id, version) VALUES ('u562-pl', 'u562-pl-s2', '${UUID.randomUUID()}');
    INSERT INTO node_payload_history (pipeline_id, node_step_id, trigger_source, captured_at, row_count, byte_size, rows) VALUES ('u562-pl', 'u562-pl-s2', 'manual', now(), 0, 0, '[]');
    INSERT INTO output_snapshot_history (output_id, pipeline_id, trigger_source, captured_at, row_count, summary) VALUES ('u562-pl-out', 'u562-pl', 'manual', now(), 0, '{}');
    INSERT INTO output_insights (output_id, pipeline_id, trigger, status, markdown) VALUES ('u562-pl-out', 'u562-pl', 'manual', 'ok', 'u562 insight');
    INSERT INTO binary_refs (id, pipeline_id, node_step_id, row_index, field_name, storage_key, mime_type, filename, size_bytes)
      VALUES ('u562-ref', 'u562-pl', 'u562-pl-s2', 0, 'f', 'images/u562-image.png', 'image/png', 'u562.png', 1);
    INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, triggered_by_user_id) VALUES ('u562-run', 'u562-pl', 'succeeded', now(), '$u');
    INSERT INTO pipeline_run_assertions (id, run_id, step_id, kind, severity, passed) VALUES ('u562-assert', 'u562-run', 'u562-pl-s2', 'not_null', 'warn', true);
    INSERT INTO pipeline_schedules (id, pipeline_id, kind, expression, timezone) VALUES ('u562-schedule', 'u562-pl', 'interval', '60', 'UTC');
    INSERT INTO pipeline_auto_run_debounce (pipeline_id, fire_at, triggered_by_user_id) VALUES ('u562-pl', now() + interval '1 day', '$u');
    INSERT INTO pipeline_run_rate_window (user_id, window_start, request_count) VALUES ('$u', now(), 1);
    INSERT INTO resource_folders (id, owner_id, kind, name) VALUES ('$pipelineFolder', '$u', 'pipeline', 'u562 pipelines');
    INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, pipeline_id) VALUES ('$u', 'pipeline', '$pipelineFolder', 'u562-pl');
    INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('pipeline', 'u562-pl', '$a', 'viewer');

    INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
      VALUES ('$credential', '$u', 'u562-connector', 'k', ''::bytea, ''::bytea, ''::bytea, ''::bytea);
    INSERT INTO connectors (id, owner_id, name, kind, base_url, credential_id) VALUES ('$connector', '$u', 'u562 connector', 'rest_api', 'https://u562.example', '$credential');
    INSERT INTO connector_completion_tokens (connector_id, user_id, token_hash, expires_at) VALUES ('$connector', '$u', 'u562-completion', now() + interval '1 day');
    INSERT INTO connector_oauth_states (state, user_id, connector_id, bound_to, code_verifier, expires_at) VALUES ('u562-state', '$u', '$connector', 'b', 'v', now() + interval '1 hour');
    INSERT INTO connector_oauth_grants (connector_id, user_id, bound_to, generation) VALUES ('$connector', '$u', 'u562-bound', '${UUID.randomUUID()}');
    $sheetsSql
    INSERT INTO google_sheets_grants (user_id, refresh_credential_id, scopes) VALUES ('$u', '$sheets', 'u562-scope');
    INSERT INTO google_sheets_grant_states (state, user_id, code_verifier, expires_at) VALUES ('u562-gstate', '$u', 'v', now() + interval '1 hour');
    $twitchSql
    $accessSql
    INSERT INTO twitch_grants (user_id, twitch_user_id, login, scopes, refresh_credential_id, access_credential_id) VALUES ('$u', 'u562-tw', 'u562login', 's', '$twitch', '$twitchAccess');
    INSERT INTO twitch_grant_states (state, user_id, code_verifier, expires_at) VALUES ('u562-tstate', '$u', 'v', now() + interval '1 hour');
    INSERT INTO api_tokens (id, user_id, token_hash, name) VALUES ('$token', '$u', 'u562-pat', 'u562 token');
    INSERT INTO mcp_refresh_families (user_id, api_token_id, client_id_hash, resource, current_jti_hash, expires_at) VALUES ('$u', '$token', 'u562-client', 'r', 'j', now() + interval '1 day');

    INSERT INTO assistant_conversations (id, owner_id, title, gcs_body_ref) VALUES ('u562-conv', '$u', 'u562 chat', 'assistant-conversations/$u/u562-conv.json');
    INSERT INTO assistant_proposal_outcomes (conversation_id, owner_id, tool_use_id, kind, status) VALUES ('u562-conv', '$u', 'u562-tool', 'dashboard', 'applied');
    INSERT INTO authoring_conversations (id, owner_id, api_history, display_turns) VALUES ('u562-authoring', '$u', '[]', '[]');
    INSERT INTO patch_set_applications (id, owner_id, applied_at, edits, created_at) VALUES ('u562-patch', '$u', now(), '[]', now());
    INSERT INTO patch_set_applied_proposals (owner_id, proposal_id) VALUES ('$u', 'u562-proposal');
    INSERT INTO assistant_daily_usage (user_id, usage_date, message_count) VALUES ('$u', current_date, 1);
    INSERT INTO invite_codes (id, code_hash, user_id, created_at) VALUES ('${UUID.randomUUID()}', 'u562-invite', '$u', now());
    INSERT INTO alert_rules (id, owner_id, metric, condition, name, severity, target_output_id) VALUES ('u562-rule', '$u', 'm', '{}', 'u562 rule', 'info', 'u562-pl-out');
    INSERT INTO alert_events (id, alert_rule_id, owner_id, value, severity, state, first_fired_at, last_evaluated_at, target_output_id)
      VALUES ('u562-event', 'u562-rule', '$u', '1', 'info', 'firing', now(), now(), 'u562-pl-out');
    INSERT INTO alert_inbox_entries (alert_event_id, owner_id, delivered_at) VALUES ('u562-event', '$u', now());
    INSERT INTO image_uploads (id, owner_id, storage_key, mime_type, filename, size_bytes, created_at) VALUES ('u562-upload', '$u', 'images/u562-upload.png', 'image/png', 'u562.png', 1, now());
    INSERT INTO user_mfa (user_id, totp_secret, enabled) VALUES ('$u', 'u562secret', false);
    INSERT INTO mfa_backup_codes (user_id, code_hash) VALUES ('$u', 'u562-backup');
    INSERT INTO mfa_login_challenges (user_id, token_hash, expires_at) VALUES ('$u', 'u562-challenge', now() + interval '5 minutes');
    INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, expires_at) VALUES ('u562-link', '$u', 'verify_email', 'u562@hel562.test', now() + interval '1 day');
    INSERT INTO product_events (user_id, event, occurred_at) VALUES ('$u', 'provenance_opened', now());
    INSERT INTO stored_object_deletions (storage_key, source_table) VALUES ('images/u562-gone.png', 'image_uploads');
    INSERT INTO hel1387_dropped_output_config_keys (output_id, output_kind, config_key, config_value, action) VALUES ('u562-pl-out', 'table', 'k', '{"v":"u562"}', 'null-value');
    INSERT INTO hel1410_migrated_output_formats (output_id, output_kind, original_format, new_format, unit_action, approximations) VALUES ('u562-pl-out', 'table', '{"u":"u562"}', 'number', 'no-text', '{}');
    INSERT INTO hel904_dropped_field_mapping_slots (panel_id, panel_kind, slot_key, slot_value) VALUES ('u562-panel', 'text', 'k', 'u562 value');
    """
  }

  /** `a`'s side: a dashboard the user edits, with a panel and a form entry of theirs on it, and a pipeline with a root on the
   *  user's source, an Output the user made there, and saved rows that name the user's image file. */
  private def others: String =
    s"""
    ${dashboard("a-dash", a)}
    ${panel("u562-on-a", "a-dash", u, "text")}
    ${source("a-ds", a, "dataset", "{}")}
    ${panel("a-form", "a-dash", a, "form", "form_config" -> """'{"dataSourceId":"a-ds","fields":[]}'""")}
    INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at, submit_user_id, submit_panel_id)
      VALUES ('a-entry', 'a-ds', 1, '{"f":{"storageKey":"$keptFile"}}', now(), now(), '$u', 'a-form');
    INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('dashboard', 'a-dash', '$u', 'editor');
    ${pipeline("a-pl", a, "u562-csv", u, """{"secondaryInput":"u562-ds"}""")}
    ${panel("a-own-panel", "a-dash", a, "output", "output_id" -> "'a-pl-out'")}
    INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data) VALUES ('a-pl', 'a-pl-s2', 0, '{"file":"images/u562-image.png"}');
    INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role) VALUES ('pipeline', 'a-pl', '$u', 'editor');
    """

  def sql: String = (own + others).replace("u562", tag)

  /** Only `u`'s own things (`a` appears as a grantee and a panel author on `u`'s dashboard). */
  def ownSql: String = own.replace("u562", tag)
}
