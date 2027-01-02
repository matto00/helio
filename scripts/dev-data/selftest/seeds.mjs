// Seed rows and whole-database fingerprints. Every id is random, so no seed can name a row anywhere else.
import { randomUUID } from "node:crypto";

export const id = () => randomUUID();

const q = (v) => (v === null || v === undefined ? "NULL" : `'${String(v).replaceAll("'", "''")}'`);

export function insert(cluster, db, table, row) {
  const cols = Object.keys(row);
  cluster.psql(
    db,
    `INSERT INTO ${table} (${cols.join(", ")}) VALUES (${cols.map((c) => q(row[c])).join(", ")});`,
  );
}

export function seeder(cluster, db) {
  const add = (table, row) => {
    insert(cluster, db, table, row);
    return row.id;
  };
  const now = new Date().toISOString();
  return {
    add,
    user(email = `dd-${id()}@example.test`) {
      return add("users", { id: id(), email });
    },
    dashboard(owner) {
      return add("dashboards", {
        id: id(),
        name: "d",
        created_by: "t",
        created_at: now,
        last_updated: now,
        appearance: "{}",
        layout: "{}",
        owner_id: owner,
      });
    },
    panel(dashboard, owner, { kind = "text", output = null } = {}) {
      return add("panels", {
        id: id(),
        dashboard_id: dashboard,
        title: "p",
        created_by: "t",
        created_at: now,
        last_updated: now,
        appearance: "{}",
        owner_id: owner,
        kind,
        output_id: output,
      });
    },
    source(owner, type = "dataset") {
      return add("data_sources", {
        id: id(),
        name: "s",
        source_type: type,
        config: "{}",
        created_at: now,
        updated_at: now,
        owner_id: owner,
      });
    },
    /** A pipeline with one root per source, written in one transaction. */
    pipeline(owner, sources) {
      const pipeline = add("pipelines", { id: id(), name: "p", owner_id: owner });
      const roots = sources.map((source, i) =>
        add("pipeline_roots", {
          id: id(),
          pipeline_id: pipeline,
          data_source_id: source,
          position: i,
        }),
      );
      return { id: pipeline, roots };
    },
    output(pipeline, owner) {
      return add("outputs", {
        id: id(),
        pipeline_id: pipeline.id,
        root_id: pipeline.roots[0],
        owner_id: owner,
        name: "o",
        kind: "table",
      });
    },
    alert(output, owner) {
      const rule = add("alert_rules", {
        id: id(),
        owner_id: owner,
        metric: "m",
        condition: "{}",
        name: "r",
        severity: "info",
        target_output_id: output,
      });
      const event = add("alert_events", {
        id: id(),
        alert_rule_id: rule,
        owner_id: owner,
        value: "1",
        severity: "info",
        state: "firing",
        first_fired_at: now,
        last_evaluated_at: now,
        target_output_id: output,
      });
      // HEL-517: its inbox entry (no `id` column: the event id is the key).
      add("alert_inbox_entries", { alert_event_id: event, owner_id: owner, delivered_at: now });
      return { rule, event };
    },
    datasetRow(source, panel = null, user = null, seq = 1) {
      return add("dataset_rows", {
        id: id(),
        data_source_id: source,
        seq,
        data: "{}",
        created_at: now,
        updated_at: now,
        submit_panel_id: panel,
        submit_user_id: user,
      });
    },
    /** A row in every table that has an owner column, a two-root pipeline and a connector with a credential. */
    everything(user) {
      const dashboard = this.dashboard(user);
      const source = this.source(user);
      const second = this.source(user);
      const pipeline = this.pipeline(user, [source, second]);
      const output = this.output(pipeline, user);
      this.panel(dashboard, user);
      const form = this.panel(dashboard, user, { kind: "form" });
      this.panel(dashboard, user, { kind: "output", output });
      this.datasetRow(source, form, user);
      this.alert(output, user);
      const credential = add("connector_credentials", {
        id: id(),
        user_id: user,
        name: "c",
        key_id: "k",
        wrapped_data_key: "\\x00",
        nonce_dek: "\\x00",
        ciphertext: "\\x00",
        nonce_value: "\\x00",
      });
      const connector = add("connectors", {
        id: id(),
        owner_id: user,
        name: "c",
        kind: "rest",
        base_url: "http://x",
        credential_id: credential,
      });
      add("user_sessions", { user_id: user, token_hash: id(), expires_at: now });
      add("resource_permissions", {
        resource_type: "dashboard",
        resource_id: id(),
        grantee_id: user,
        role: "viewer",
      });
      add("user_dashboard_zoom", { user_id: user, dashboard_id: dashboard, zoom_level: 1 });
      const token = add("api_tokens", { id: id(), user_id: user, token_hash: id(), name: "t" });
      add("image_uploads", {
        id: id(),
        owner_id: user,
        storage_key: id(),
        mime_type: "image/png",
        filename: "f",
        size_bytes: 1,
      });
      add("authoring_conversations", {
        id: id(),
        owner_id: user,
        api_history: "[]",
        display_turns: "[]",
      });
      add("patch_set_applications", {
        id: id(),
        owner_id: user,
        applied_at: now,
        edits: "[]",
        created_at: now,
      });
      const conversation = add("assistant_conversations", {
        id: id(),
        owner_id: user,
        title: "t",
        gcs_body_ref: "g",
      });
      add("agent_preferences", { user_id: user });
      add("agent_memory", { id: id(), owner_id: user, kind: "k", content: "c" });
      add("assistant_daily_usage", { user_id: user, usage_date: "2026-01-01", message_count: 1 });
      add("user_mfa", { user_id: user, totp_secret: "s" });
      add("mfa_backup_codes", { user_id: user, code_hash: id() });
      add("mfa_login_challenges", { user_id: user, token_hash: id(), expires_at: now });
      add("invite_codes", { id: id(), code_hash: id(), user_id: user, created_at: now });
      add("share_tokens", { dashboard_id: dashboard, user_id: user, token_hash: id() });
      add("connector_completion_tokens", {
        connector_id: connector,
        user_id: user,
        token_hash: id(),
        expires_at: now,
      });
      add("pipeline_run_rate_window", { user_id: user, window_start: now, request_count: 1 });
      add("product_events", { user_id: user, event: "signup_completed", occurred_at: now });
      add("patch_set_applied_proposals", { owner_id: user, proposal_id: "p" });
      const dashFolder = add("dashboard_folders", { id: id(), owner_id: user, name: id() });
      add("dashboard_folder_assignments", {
        owner_id: user,
        dashboard_id: dashboard,
        folder_id: dashFolder,
      });
      const folder = add("resource_folders", {
        id: id(),
        owner_id: user,
        kind: "source",
        name: id(),
      });
      add("resource_folder_assignments", {
        owner_id: user,
        kind: "source",
        folder_id: folder,
        data_source_id: source,
      });
      add("mcp_refresh_families", {
        user_id: user,
        api_token_id: token,
        client_id_hash: "c",
        resource: "r",
        current_jti_hash: "j",
        expires_at: now,
      });
      add("assistant_proposal_outcomes", {
        conversation_id: conversation,
        owner_id: user,
        tool_use_id: "t",
        kind: "dashboard",
        status: "applied",
      });
      add("email_link_tokens", {
        token_hash: id(),
        user_id: user,
        purpose: "verify_email",
        email: "a@example.test",
        expires_at: now,
      });
      add("account_deletions", { user_id: user, not_before: now });
      add("google_sheets_grant_states", {
        state: id(),
        user_id: user,
        code_verifier: "v",
        expires_at: now,
      });
      add("google_sheets_grants", {
        user_id: user,
        refresh_credential_id: credential,
        scopes: "s",
      });
      add("twitch_grant_states", {
        state: id(),
        user_id: user,
        code_verifier: "v",
        expires_at: now,
      });
      // Its own two token rows, as a real grant has, so the delete is shown to remove them too.
      const token_row = (name) =>
        add("connector_credentials", {
          id: id(),
          user_id: user,
          name,
          key_id: "k",
          wrapped_data_key: "\\x00",
          nonce_dek: "\\x00",
          ciphertext: "\\x00",
          nonce_value: "\\x00",
        });
      add("twitch_grants", {
        user_id: user,
        twitch_user_id: "1",
        login: "l",
        scopes: "s",
        refresh_credential_id: token_row("twitch:refresh"),
        access_credential_id: token_row("twitch:access"),
      });
      // HEL-2275: a connector's open sign-in and its grant, with two token rows of its own.
      add("connector_oauth_states", {
        state: id(),
        user_id: user,
        connector_id: connector,
        bound_to: "b",
        code_verifier: "v",
        expires_at: now,
      });
      add("connector_oauth_grants", {
        connector_id: connector,
        user_id: user,
        bound_to: "b",
        generation: id(),
        refresh_credential_id: token_row("connector-oauth:refresh"),
        access_credential_id: token_row("connector-oauth:access"),
      });
    },
  };
}

/** `table -> "count md5"` for every public table, so "nothing changed" means byte for byte. */
export function fingerprint(cluster, db) {
  const tables = cluster
    .psql(db, "SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY 1;")
    .split("\n");
  const sql = tables
    .map(
      (t) =>
        `SELECT '${t}', count(*), md5(coalesce(string_agg(x::text, ',' ORDER BY x::text), '')) FROM public.${t} x`,
    )
    .join(" UNION ALL ");
  return cluster.psql(db, `${sql};`);
}

/** Every `table.column` that references users and removes its row with the user. */
export function ownerColumns(cluster, db) {
  return cluster
    .psql(
      db,
      `SELECT c.conrelid::regclass, a.attname FROM pg_constraint c
      JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
      WHERE c.contype = 'f' AND c.confrelid = 'users'::regclass AND c.confdeltype <> 'n';`,
    )
    .split("\n")
    .map((line) => line.split("|"));
}

export const count = (cluster, db, table, column, value) =>
  Number(cluster.psql(db, `SELECT count(*) FROM ${table} WHERE ${column} = ${q(value)};`));
