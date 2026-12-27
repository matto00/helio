package com.helio.domain.features

import com.helio.domain.model.UserTier

/** HEL-2216: one feature flag. `name` is camelCase because it is a JSON key on the wire (`UserResponse.features`); `description` says what
 *  the flag controls; `onFor` is the account tiers it is on for (empty: off for everyone). */
final case class FeatureFlag(name: String, description: String, onFor: Set[UserTier])

/** HEL-2216: THE config object. Every feature flag of the backend is declared here, and nowhere else.
 *
 *  - Turn a flag on or off for a group: edit its `onFor` line (for example `onFor = Set(UserTier.Owner)` to turn it on for the owner tier
 *    only, `Set()` for nobody). No other file changes.
 *  - Add a flag: one `val` below, one entry in [[all]], then the check at each refusal point (the backend) and component (the frontend)
 *    that the feature has. `docs/feature-flags.md` has the whole how-to, and says to delete a flag once its feature is fully live.
 *
 *  `HELIO_FEATURE_FLAGS` can override any of these at startup without a release (see [[FeatureFlagResolver]]). */
object FeatureFlags {

  val GoogleSheets: FeatureFlag = FeatureFlag(
    "googleSheets",
    "Google Sheets sources: the Add source tile, the grant and every Sheets read.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** The curated text of a Sheets read refused because the connector owner's tier has [[GoogleSheets]] off. It lives in the domain layer so the engine
   *  can recognise it as a curated refusal (`SourceReadLimits.isLimitError`): a run reports it as is and logs it at WARN, with no stack. */
  val GoogleSheetsOffMessage: String = "Google Sheets is turned off for this account. The source and its data are kept."

  /** HEL-564: Google Cloud Storage sources, read with the user's own service-account key. Off for every tier (owner ruling 2026-12-23). It also
   *  needs connector-secret encryption to store a key, so `FeatureFlagWiring` resolves it off while `CONNECTOR_MASTER_KEY`/`_ID` are unset. */
  val GcsSource: FeatureFlag = FeatureFlag(
    "gcsSource",
    "Google Cloud Storage sources: the Add source tile, create, config edit and every read.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** The curated text of a `gcs` read refused because the source owner's tier has [[GcsSource]] off (a limit-style refusal, see `SourceReadLimits.isLimitError`). */
  val GcsSourceOffMessage: String = "Google Cloud Storage is turned off for this account. The source and its data are kept."

  /** HEL-2252: Google BigQuery sources, read with the user's own service-account key. Off for every tier (owner ruling 2026-12-23). The key is stored
   *  as `gcs` keys are, so `FeatureFlagWiring` resolves it off while `CONNECTOR_MASTER_KEY`/`_ID` are unset. */
  val BigQuerySource: FeatureFlag = FeatureFlag(
    "bigquerySource",
    "Google BigQuery sources: the Add source tile, create, config edit and every read.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** The curated text of a `bigquery` read refused because the source owner's tier has [[BigQuerySource]] off (a limit-style refusal, see `SourceReadLimits.isLimitError`). */
  val BigQuerySourceOffMessage: String = "Google BigQuery is turned off for this account. The source and its data are kept."

  /** HEL-568: Amazon S3 (and S3-compatible) sources, read with the user's own access key. Off for every tier (owner ruling 2026-12-23). Like
   *  [[GcsSource]] it needs connector-secret encryption to store a key, so `FeatureFlagWiring` resolves it off while `CONNECTOR_MASTER_KEY`/`_ID` are unset. */
  val S3Source: FeatureFlag = FeatureFlag(
    "s3Source",
    "Amazon S3 sources: the Add source tile, create, config edit and every read.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** The curated text of an `s3` read refused because the source owner's tier has [[S3Source]] off (a limit-style refusal, see `SourceReadLimits.isLimitError`). */
  val S3SourceOffMessage: String = "Amazon S3 is turned off for this account. The source and its data are kept."

  /** HEL-604: incoming-webhook sources. Off for every tier. It holds no connector secret, so it needs no encryption settings. */
  val WebhookSource: FeatureFlag = FeatureFlag(
    "webhookSource",
    "Incoming webhook sources: the Add source tile, create, ingest token creation and the delivery endpoint.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** HEL-2257: Twitch sources, read with the user's own Twitch grant. Off for every tier; it must not be on in a release without HEL-2265 (saved rows
   *  deleted with their pipeline). `FeatureFlagWiring` also resolves it off while a `TWITCH_*` setting or `CONNECTOR_MASTER_KEY`/`_ID` is unset. */
  val TwitchSource: FeatureFlag = FeatureFlag(
    "twitchSource",
    "Twitch sources: the Add source tile, connecting, create, config edit and every read.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** The curated text of a `twitch` read refused because the source owner's tier has [[TwitchSource]] off (see `TwitchMessages`). */
  val TwitchSourceOffMessage: String = "Twitch is turned off for this account. The source and its data are kept."

  /** HEL-542: Snowflake sources, read with the user's own key pair; reads use their warehouse credits. Off for every tier. The key is stored as
   *  `gcs` keys are, so `FeatureFlagWiring` resolves it off while `CONNECTOR_MASTER_KEY`/`_ID` are unset. HEL-2288 (samples load on request)
   *  must be on main before it is turned on. */
  val SnowflakeSource: FeatureFlag = FeatureFlag(
    "snowflakeSource",
    "Snowflake sources: the Add source tile, create, config edit and every read.",
    onFor = Set() // e.g. Set(UserTier.Owner) to turn it on for the owner only
  )

  /** The curated text of a `snowflake` read refused because the source owner's tier has [[SnowflakeSource]] off (a limit-style refusal). */
  val SnowflakeSourceOffMessage: String = "Snowflake is turned off for this account. The source and its data are kept."

  /** Every declared flag, in the order `/me` lists them. A spec fails when a flag declared above is missing here. */
  val all: Vector[FeatureFlag] = Vector(GoogleSheets, GcsSource, BigQuerySource, S3Source, WebhookSource, TwitchSource, SnowflakeSource)
}
