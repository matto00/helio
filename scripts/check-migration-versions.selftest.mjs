#!/usr/bin/env node
// HEL-1996: self-test for check-migration-versions.mjs. Pure functions on in-memory name lists, plus the real CLI
// as a subprocess (default mode and --ref mode) against throwaway directories / git repos. Every case asserts on the
// message text, never on an exit code alone. The throwaway repo lives in os.tmpdir() and is removed in `finally`.
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  findClashes,
  formatFailure,
  nextFreeVersion,
  parseVersion,
} from "./check-migration-versions.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const script = join(here, "check-migration-versions.mjs");
const realRoot = join(here, "..");
const DIR = "backend/src/main/resources/db/migration";

// The real listing of commit 3a4d75ab3 (HEL-1858, the V153 duplicate), as basenames, so the case needs no git history.
const REAL_AT_3A4D75AB3 = `
V100__zero_root_guard_rls_independent.sql V101__share_tokens.sql V102__share_tokens_privileged_grant.sql
V103__pending_connectors.sql V104__pipeline_run_truncation_signal.sql V105__oauth_states.sql
V106__dataset_rows.sql V107__add_writeback_ops.sql V108__add_form_panel_kind.sql
V109__pipeline_run_rate_window.sql V10__owner_id.sql V110__pipeline_auto_run_debounce.sql
V111__safe_cast_functions.sql V112__add_output_panel_controls.sql V113__product_events.sql
V114__backfill_signup_completed_events.sql V115__output_snapshot_history.sql V116__node_payload_history.sql
V117__migrate_v94_dead_output_config_keys.sql V118__map_legacy_metric_format_objects.sql
V119__data_sources_image_uploads_owner_fk.sql V11__user_sessions_complete.sql
V120__history_retention_captured_at_indexes.sql V121__monthly_active_users.sql
V122__strip_deleted_panel_layout_items.sql V123__strip_existing_ghost_layout_items.sql
V124__pipeline_runs_triggered_by_user.sql V125__auto_run_debounce_guard_retry_count.sql
V126__pipeline_runs_heartbeat.sql V127__dashboard_layout_version.sql V128__stored_object_deletions.sql
V129__lock_panels_for_deletion.sql V12__add_computed_fields_to_data_types.sql
V130__lock_dashboards_for_output_deletion.sql V131__patch_set_applied_proposals.sql
V132__form_and_conversation_object_deletions.sql V133__pipeline_run_rate_window_user_cascade.sql
V134__dashboard_folders.sql V135__pipeline_run_step_row_counts.sql
V136__pipeline_runs_pipeline_started_idx.sql V137__lock_pipelines_for_definition_writes.sql
V13__add_sql_source_type.sql V140__assistant_conversation_model.sql V141__outputs_kind_insight.sql
V144__auto_run_debounce_write_generation.sql V145__output_insights.sql
V146__auto_run_debounce_triggered_by.sql V147__mcp_refresh_families.sql V148__users_email_lower_unique.sql
V149__dataset_rows_submit_key.sql V14__data_sources_owner.sql V150__dashboard_write_access_fn.sql
V151__data_source_paging_warning.sql V152__login_attempts.sql V153__cap_api_token_expiry.sql
V153__oauth_states_binding_and_pkce.sql V15__data_types_owner.sql V16__resource_permissions.sql
V17__add_owner_indexes.sql V18__user_preferences.sql V19__panel_content.sql V1__init.sql
V20__image_panel_type.sql V21__divider_panel_type.sql V22__pipelines.sql V23__pipeline_steps.sql
V24__pipeline_runs.sql V25__add_select_op.sql V26__add_limit_op.sql V27__add_sort_op.sql
V28__pipeline_runs_dry_run_status.sql V29__data_type_rows.sql V2__cascade_delete.sql
V30__pipeline_last_run_row_count.sql V31__add_aggregate_op.sql V32__pipelines_owner.sql
V33__jsonb_columns.sql V34__rls_privileged_role.sql V35__rls_owner_only_tables.sql
V36__rls_sharing_aware_tables.sql V37__rls_performance_indexes.sql V38__rls_privileged_grants.sql
V39__pipeline_sharing_grants.sql V3__panel_type.sql V40__fix_rls_policy_function_recursion.sql
V41__pipeline_only_panel_binding.sql V42__api_tokens.sql V43__panel_aggregation_column.sql
V44__panel_metric_literal_columns.sql V45__hash_session_tokens.sql V46__binary_refs.sql
V47__add_text_source_type.sql V48__add_pdf_source_type.sql V49__add_image_source_type.sql
V4__data_sources_and_types.sql V50__add_splittext_op.sql V51__add_extractheadings_op.sql
V52__add_chunkbytokencount_op.sql V53__panel_column_widths.sql V54__image_uploads.sql
V55__panel_table_display_config.sql V56__panel_chart_options.sql V57__panel_collection_options.sql
V58__panel_timeline_options.sql V59__panel_caption_annotation.sql V5__panel_type_binding.sql
V60__alert_rules.sql V61__alert_events.sql V62__pipeline_schedules.sql V63__pipeline_run_trigger_source.sql
V64__add_datebucket_op.sql V65__add_pivot_op.sql V66__add_window_op.sql V67__add_unpivot_op.sql
V68__add_dedupe_op.sql V69__add_fillnull_op.sql V6__users.sql V70__add_stringops_op.sql V71__add_union_op.sql
V72__add_lookup_op.sql V73__add_resource_tag.sql V74__api_token_scope_and_run_audit.sql V75__metrics.sql
V76__panel_metric_id.sql V77__authoring_conversations.sql V78__refinement_conversations.sql
V79__patch_set_applications.sql V7__user_sessions.sql V80__assistant_conversations.sql
V81__agent_preferences.sql V82__agent_memory.sql V83__add_assert_op.sql V84__pipeline_run_assertions.sql
V85__pipeline_last_source_schema.sql V86__pipeline_steps_enabled.sql
V87__assistant_conversation_idempotency_key.sql V88__user_tier.sql V89__totp_mfa.sql V8__google_oauth.sql
V90__invite_codes.sql V91__audit_events.sql V92__connector_credentials.sql V93__connectors.sql
V94__outputs_model.sql V95__dashboard_tag.sql V96__canonicalize_inferred_schema_type.sql
V97__discriminated_secondary_input.sql V98__pipeline_roots.sql V99__prevent_zero_root_pipelines.sql
V9__users_schema_fix.sql
`
  .split(/\s+/)
  .filter(Boolean);

let failed = 0;
function expect(name, ok, detail) {
  console.log(`${ok ? "PASS" : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}`);
  if (!ok) failed++;
}
const has = (text, ...parts) => parts.every((p) => text.includes(p));

// Child git/node processes must not inherit a hook's GIT_* variables (HEL-657).
function cleanEnv() {
  const env = { ...process.env };
  for (const k of ["GIT_DIR", "GIT_INDEX_FILE", "GIT_WORK_TREE", "GIT_PREFIX"]) delete env[k];
  return env;
}
function git(cwd, ...args) {
  return execFileSync("git", args, {
    cwd,
    env: cleanEnv(),
    stdio: ["ignore", "pipe", "pipe"],
  }).toString();
}
function cli(args) {
  const r = spawnSync(process.execPath, [script, ...args], { env: cleanEnv(), encoding: "utf8" });
  return { code: r.status, out: `${r.stdout}${r.stderr}` };
}
function writeMigrations(root, relNames) {
  for (const rel of relNames) {
    const file = join(root, DIR, rel);
    mkdirSync(dirname(file), { recursive: true });
    writeFileSync(file, "-- test\n");
  }
}

// ---- pure functions ----
const repro = findClashes(REAL_AT_3A4D75AB3);
const reproNext = nextFreeVersion(REAL_AT_3A4D75AB3);
const reproMsg = formatFailure(repro, reproNext, "test listing");
expect("repro: exactly one clash", repro.length === 1, JSON.stringify(repro));
expect(
  "repro: message names both V153 files and V154",
  has(
    reproMsg,
    "V153__oauth_states_binding_and_pkce.sql",
    "V153__cap_api_token_expiry.sql",
    "V154",
  ),
  reproMsg,
);
expect(
  "clean list has no clash",
  findClashes(["V1__a.sql", "V2__b.sql", "V10__c.sql"]).length === 0,
  "clash",
);
expect(
  "V153 and V0153 clash",
  findClashes(["V153__a.sql", "V0153__b.sql"]).length === 1,
  "no clash",
);
expect(
  "V153 and V153_0 clash",
  findClashes(["V153__a.sql", "V153_0__b.sql"]).length === 1,
  "no clash",
);
expect("V1_2 and V1.2 clash", findClashes(["V1_2__a.sql", "V1.2__b.sql"]).length === 1, "no clash");
expect(
  "V1_2 and V1_20 do not clash",
  findClashes(["V1_2__a.sql", "V1_20__b.sql"]).length === 0,
  "clash",
);
expect(
  "R__ and non-.sql files are ignored",
  findClashes(["R__a.sql", "R__a.sql", "V5__x.txt", "V5__y.txt", "V5__z.sql", "notes.md"])
    .length === 0 &&
    parseVersion("R__a.sql") === null &&
    parseVersion("V5__x.txt") === null,
  "counted",
);
const three = formatFailure(findClashes(["V7__a.sql", "V7__b.sql", "V07__c.sql"]), "V8", "x");
expect(
  "three-way clash lists all three",
  has(three, "V7__a.sql", "V7__b.sql", "V07__c.sql"),
  three,
);
expect(
  "next free version is highest + 1",
  nextFreeVersion(["V9__a.sql", "V100__b.sql"]) === "V101",
  "wrong",
);
expect(
  "a clash is found among basenames only",
  parseVersion("db/migration/V1__a.sql") === null,
  "path matched",
);

// Flyway 10.20.1 (default config) resolves these as versioned migrations too: case-insensitive `.sql` suffix and an
// optional description (StringUtils.startsAndEndsWith, ResourceNameParser). Probe: evidence/flyway-name-forms-probe.txt.
for (const other of ["V155__b.SQL", "V155__.sql", "V155.sql", "V155__b.Sql"]) {
  expect(
    `V155__a.sql clashes with ${other}`,
    findClashes(["V155__a.sql", other]).length === 1,
    "no clash",
  );
}
expect(
  "name forms: V stays case-sensitive, V155___x.sql is 155, non-.sql and bare V are ignored",
  parseVersion("v155__a.sql") === null &&
    parseVersion("V155___x.sql")?.key === "155" &&
    parseVersion("V155__a.sql.bak") === null &&
    parseVersion("V.sql") === null &&
    parseVersion("U155__a.sql") === null &&
    parseVersion("B155__a.sql") === null,
  "wrong parse",
);

// ---- the real CLI, default mode ----
const real = cli([]);
expect("control: the real tree passes", real.code === 0, real.out);

const scratch = mkdtempSync(join(tmpdir(), "hel1996-"));
try {
  const sub = join(scratch, "sub");
  writeMigrations(sub, ["V1__a.sql", "nested/V5__x.sql", "V5__y.sql"]);
  const rec = cli(["--root", sub]);
  expect(
    "cli: duplicate inside a subdirectory is caught",
    rec.code !== 0 && has(rec.out, "V5__x.sql", "V5__y.sql", "V6"),
    rec.out,
  );

  const empty = join(scratch, "empty");
  mkdirSync(join(empty, DIR), { recursive: true });
  const none = cli(["--root", empty]);
  expect(
    "cli: an empty listing fails closed",
    none.code !== 0 && has(none.out, "no versioned migrations"),
    none.out,
  );

  const clean = join(scratch, "clean");
  writeMigrations(clean, ["V1__a.sql", "V2__b.sql"]);
  const ok = cli(["--root", clean]);
  expect("cli: a clean directory passes", ok.code === 0, ok.out);

  const forms = join(scratch, "forms");
  writeMigrations(forms, ["V1__init.sql", "V155__a.sql", "V155__b.SQL"]);
  const formsRed = cli(["--root", forms]);
  expect(
    "cli: an upper-case-suffix duplicate is red, naming both files",
    formsRed.code !== 0 && has(formsRed.out, "V155__a.sql", "V155__b.SQL", "V156"),
    formsRed.out,
  );
  const bare = join(scratch, "bare");
  writeMigrations(bare, ["V1__init.sql", "V155.sql", "V155__.sql"]);
  const bareRed = cli(["--root", bare]);
  expect(
    "cli: a no-description duplicate is red, naming both files",
    bareRed.code !== 0 && has(bareRed.out, "V155.sql", "V155__.sql"),
    bareRed.out,
  );

  // ---- --ref mode against a throwaway repo ----
  const repo = join(scratch, "repo");
  mkdirSync(repo);
  git(repo, "init", "-q");
  git(repo, "config", "user.email", "t@example.invalid");
  git(repo, "config", "user.name", "t");
  git(repo, "config", "commit.gpgsign", "false");
  writeMigrations(repo, ["V1__a.sql", "V2__b.sql"]);
  git(repo, "add", "-A");
  git(repo, "commit", "-q", "-m", "clean");
  const cleanSha = git(repo, "rev-parse", "HEAD").trim();
  writeMigrations(repo, ["deeper/V2__dup.sql"]);
  git(repo, "add", "-A");
  git(repo, "commit", "-q", "-m", "dup");
  const dupSha = git(repo, "rev-parse", "HEAD").trim();

  const refDup = cli(["--root", repo, "--ref", dupSha]);
  expect(
    "cli --ref: a commit with a duplicate is red, naming both files and the next version",
    refDup.code !== 0 && has(refDup.out, "V2__b.sql", "V2__dup.sql", "V3"),
    refDup.out,
  );
  const refClean = cli(["--root", repo, "--ref", cleanSha]);
  expect("cli --ref: a clean commit passes", refClean.code === 0, refClean.out);
  const refUnknown = cli(["--root", repo, "--ref", "no-such-ref-hel1996"]);
  expect(
    "cli --ref: an unknown ref fails, naming it",
    refUnknown.code !== 0 && has(refUnknown.out, "no-such-ref-hel1996"),
    refUnknown.out,
  );
  // git C-quotes non-ASCII paths unless `-z` is used; a dropped name would hide a real duplicate.
  writeMigrations(repo, ["V3__a.sql", "V3__café.sql"]);
  git(repo, "add", "-A");
  git(repo, "commit", "-q", "-m", "non-ascii dup");
  const refAscii = cli(["--root", repo, "--ref", "HEAD"]);
  expect(
    "cli --ref: a same-version pair with a non-ASCII name is red, naming both files",
    refAscii.code !== 0 && has(refAscii.out, "V3__a.sql", "V3__café.sql"),
    refAscii.out,
  );
  git(repo, "rm", "-q", "-r", DIR);
  git(repo, "commit", "-q", "-m", "no migrations");
  const refNone = cli(["--root", repo, "--ref", "HEAD"]);
  expect(
    "cli --ref: a commit with no migrations fails closed",
    refNone.code !== 0 && has(refNone.out, "no versioned migrations"),
    refNone.out,
  );
} finally {
  rmSync(scratch, { recursive: true, force: true });
}

// The repro ref is checked against the real object database only when it exists locally (CI checkouts are shallow).
try {
  git(realRoot, "cat-file", "-e", "3a4d75ab3^{commit}");
  const live = cli(["--ref", "3a4d75ab3"]);
  expect(
    "cli --ref 3a4d75ab3: the real V153 duplicate is red",
    live.code !== 0 && has(live.out, "V153__cap_api_token_expiry.sql", "V154"),
    live.out,
  );
} catch {
  console.log("SKIP cli --ref 3a4d75ab3 (commit not in this checkout)");
}

if (failed > 0) {
  console.error(`${failed} check(s) failed`);
  process.exit(1);
}
console.log("check-migration-versions selftest passed");
