package com.helio.infrastructure.persistence.audit

/** The server copy of the label text the web client shows for an audit row (HEL-2047 design.md D2), used only to
 *  ORDER BY what the user reads. `AuditEventSortSeamSpec` pins both maps to `shared-test-fixtures/audit-sort/labels.json`,
 *  and the client's own test pins `ACTION_LABELS` and `actorLabel()` to the same file, so a label added on one side only
 *  turns a test red. An action with no entry sorts by its code, exactly as the client displays it; an unknown source
 *  likewise. */
object AuditEventLabels {

  val actions: Map[String, String] = Map(
    "dashboard.create"                 -> "Created dashboard",
    "dashboard.duplicate"              -> "Duplicated dashboard",
    "dashboard.update"                 -> "Updated dashboard",
    "dashboard.delete"                 -> "Deleted dashboard",
    "dashboard.contents.replace"       -> "Replaced dashboard contents",
    "dashboard.import"                 -> "Imported dashboard",
    "dashboard.layout.repair"          -> "Repaired dashboard layout",
    "panel.create"                     -> "Created panel",
    "panel.duplicate"                  -> "Duplicated panel",
    "panel.update"                     -> "Updated panel",
    "panel.delete"                     -> "Deleted panel",
    "panel.batch_create"               -> "Created panels (batch)",
    "panel.batch_update"               -> "Updated panels (batch)",
    "pipeline.create"                  -> "Created pipeline",
    "pipeline.update"                  -> "Updated pipeline",
    "pipeline.delete"                  -> "Deleted pipeline",
    "pipeline.step.create"             -> "Added pipeline step",
    "pipeline.step.reorder"            -> "Reordered pipeline steps",
    "pipeline.step.update"             -> "Updated pipeline step",
    "pipeline.step.delete"             -> "Deleted pipeline step",
    "pipeline.step.duplicate"          -> "Duplicated pipeline step",
    "pipeline.run.submit"              -> "Ran pipeline",
    "pipeline.schedule.upsert"         -> "Set pipeline schedule",
    "pipeline.schedule.delete"         -> "Removed pipeline schedule",
    "pipeline.schedule.slow"           -> "Slowed pipeline schedule to 1 minute",
    "data_source.create"               -> "Created data source",
    "data_source.update"               -> "Updated data source",
    "data_source.delete"               -> "Deleted data source",
    "data_source.ingest_token.create"  -> "Created webhook ingest token",
    "data_source.ingest_token.revoke"  -> "Revoked webhook ingest token",
    "data_source.signing_secret.create" -> "Set webhook signing secret",
    "data_source.signing_secret.revoke" -> "Removed webhook signing secret",
    "image_upload.create"              -> "Uploaded image",
    "data_type.update"                 -> "Updated data type",
    "data_type.delete"                 -> "Deleted data type",
    "auth.register"                    -> "Registered account",
    "auth.login"                       -> "Signed in",
    "auth.login.challenged"            -> "Signed in (MFA challenge)",
    "auth.login.failed"                -> "Failed sign-in attempt",
    "auth.logout"                      -> "Signed out",
    "auth.mfa.enable"                  -> "Enabled two-factor authentication",
    "auth.mfa.backup_codes.regenerate" -> "Regenerated MFA backup codes",
    "auth.mfa.disable"                 -> "Disabled two-factor authentication",
    "token.create"                     -> "Created personal access token",
    "token.revoke"                     -> "Revoked personal access token",
    "ratelimit.trip"                   -> "Rate limit triggered"
  )

  /** The actor text by `source` value (the web client's `actorLabel()`). */
  val actors: Map[String, String] = Map(
    "ui"     -> "You (browser)",
    "pat"    -> "You (API token)",
    "system" -> "System",
    "mcp"    -> "You (mcp)"
  )
}
