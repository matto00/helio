package com.helio.domain.connectors

import com.helio.domain.connectors.{ConnectorAuthType => Auth}
import com.helio.domain.features.{FeatureFlag, FeatureFlags}

/** The static, ordered brand list the picker renders (HEL-2181). Order is picker order. The eight shipped kind brands
 *  are generic, one per source kind, with plain icons (Google BigQuery, the eighth, behind a flag since HEL-2252); a flagged kind brand
 *  (Google Cloud Storage, HEL-564) and brands built on a kind (Google Sheets, HEL-514) follow them. No
 *  third-party logo ships until its usage rules have been checked and allow it.
 *
 *  Reads `ConnectorRegistry` only through [[violations]] (a lazy call), so it adds no initialisation cycle with
 *  `DataSourceKind.All`. */
object ConnectorBrandRegistry {

  private def generic(
      kind: String,
      displayName: String,
      transport: ConnectorTransport,
      authTypes: Vector[ConnectorAuthType],
      iconKey: String
  ): ConnectorBrand =
    ConnectorBrand(kind, displayName, kind, transport, authTypes, BrandIcon.Generic(iconKey), None, LogoUsage.NoThirdPartyMark)

  val all: Vector[ConnectorBrand] = Vector(
    generic("rest_api", "REST API", ConnectorTransport.Http, Vector(Auth.NoAuth, Auth.Bearer, Auth.ApiKey, Auth.OAuth2ClientCredentials, Auth.OAuth2AuthorizationCode), "globe"),
    generic("csv", "CSV File", ConnectorTransport.File, Vector(Auth.NoAuth), "file-spreadsheet"),
    generic("dataset", "Manual", ConnectorTransport.Manual, Vector(Auth.NoAuth), "table"),
    generic("sql", "SQL Database", ConnectorTransport.Sql, Vector(Auth.Basic), "database"),
    generic("text", "Text/Markdown", ConnectorTransport.File, Vector(Auth.NoAuth), "file-text"),
    generic("pdf", "PDF", ConnectorTransport.File, Vector(Auth.NoAuth), "file"),
    generic("image", "Image", ConnectorTransport.File, Vector(Auth.NoAuth), "image"),
    // HEL-527: no Google logo ships (Google Cloud's brand rules were not checked for this use), so a generic icon. HEL-2252: behind the
    // bigquerySource flag.
    generic("bigquery", "Google BigQuery", ConnectorTransport.Http, Vector(Auth.ServiceAccount), "warehouse").copy(feature = Some(FeatureFlags.BigQuerySource)),
    // HEL-564: a Cloud Storage tile on the object_storage transport, behind the gcsSource flag. No Google logo: the Cloud Storage product icon needs
    // Google's approval form (brand-check.md in the change), which Helio has not filed, so a generic icon.
    ConnectorBrand(
      id          = "gcs",
      displayName = "Google Cloud Storage",
      kind        = "gcs",
      transport   = ConnectorTransport.ObjectStorage,
      authTypes   = Vector(Auth.ServiceAccount),
      icon        = BrandIcon.Generic("cloud"),
      defaultBaseUrl = None,
      logoUsage   = LogoUsage.NoThirdPartyMark,
      feature     = Some(FeatureFlags.GcsSource)
    ),
    // HEL-568: an Amazon S3 tile, behind the s3Source flag. No AWS logo or product icon: AWS's trademark guidelines need its written permission for
    // both (brand-check.md in the change), so a generic icon and the plain-text name (fair use).
    ConnectorBrand(
      id          = "s3",
      displayName = "Amazon S3",
      kind        = "s3",
      transport   = ConnectorTransport.ObjectStorage,
      authTypes   = Vector(Auth.AccessKey),
      icon        = BrandIcon.Generic("hard-drive"),
      defaultBaseUrl = None,
      logoUsage   = LogoUsage.NoThirdPartyMark,
      feature     = Some(FeatureFlags.S3Source)
    ),
    // HEL-604: a push source, behind the webhookSource flag. The wording keeps it apart from the pipeline-run hook.
    ConnectorBrand(
      id          = "webhook",
      displayName = "Incoming webhook",
      kind        = "webhook",
      transport   = ConnectorTransport.Push,
      authTypes   = Vector(Auth.NoAuth),
      icon        = BrandIcon.Generic("webhook"),
      defaultBaseUrl = None,
      logoUsage   = LogoUsage.NoThirdPartyMark,
      feature     = Some(FeatureFlags.WebhookSource)
    ),
    // HEL-2257: a Twitch tile, behind the twitchSource flag. Twitch's logo rules could not be read (design U4), so a generic icon and the plain
    // name. It names no oauthProvider: the source's own kind holds the grant, and no Connector is created.
    ConnectorBrand(
      id          = "twitch",
      displayName = "Twitch",
      kind        = "twitch",
      transport   = ConnectorTransport.Http,
      authTypes   = Vector(Auth.OAuth2),
      icon        = BrandIcon.Generic("radio"),
      defaultBaseUrl = None,
      logoUsage   = LogoUsage.NoThirdPartyMark,
      feature     = Some(FeatureFlags.TwitchSource)
    ),
    // HEL-542: behind the snowflakeSource flag. A generic icon: Snowflake's brand guidelines were not checked for this use, so no logo ships.
    generic("snowflake", "Snowflake", ConnectorTransport.Http, Vector(Auth.KeyPair), "warehouse").copy(feature = Some(FeatureFlags.SnowflakeSource)),
    // HEL-514: after every generic brand. A Sheets source is a rest_api source on an oauth2 connector, not a new kind. No Google logo
    // ships: Google's brand rules (Partner Marketing Hub, read 2026-12-20) need an approval form Helio has not filed, so a generic icon.
    ConnectorBrand(
      id             = "google_sheets",
      displayName    = "Google Sheets",
      kind           = "rest_api",
      transport      = ConnectorTransport.Http,
      authTypes      = Vector(Auth.OAuth2),
      icon           = BrandIcon.Generic("sheet"),
      defaultBaseUrl = Some(GoogleSheetsApi.BaseUrl),
      logoUsage      = LogoUsage.NoThirdPartyMark,
      oauthProvider  = Some(GoogleSheetsApi.Provider),
      feature        = Some(FeatureFlags.GoogleSheets)
    )
  )

  /** HEL-2216 D8: the ONE filter of the list `GET /api/connector-brands` serves: a brand tied to a feature flag is listed only when
   *  `isOn(flag)` (the caller's own answer). Nothing else filters the list. */
  def visible(isOn: FeatureFlag => Boolean): Vector[ConnectorBrand] = all.filter(_.feature.forall(isOn))

  /** Every broken invariant in `brands`, as readable messages; empty when the list is sound. The invariant test runs
   *  this over [[all]]; a unit test feeds it broken lists to prove each rule can fail. */
  def violations(brands: Vector[ConnectorBrand]): Vector[String] = {
    val dupes = brands.groupBy(_.id).collect { case (id, bs) if bs.size > 1 => s"duplicate brand id '$id'" }.toVector
    val perBrand = brands.flatMap { b =>
      val kindProblem = ConnectorRegistry.all.find(_.kind == b.kind) match {
        case None => Vector(s"brand '${b.id}' names unknown kind '${b.kind}'")
        case Some(meta) if meta.transport != b.transport =>
          Vector(s"brand '${b.id}' transport ${b.transport.wire} differs from kind '${b.kind}' transport ${meta.transport.wire}")
        case Some(_) => Vector.empty
      }
      val logoProblem = (b.icon, b.logoUsage) match {
        case (_: BrandIcon.Logo, _: LogoUsage.Checked) => Vector.empty
        case (_: BrandIcon.Logo, _)                    => Vector(s"brand '${b.id}' ships a logo with no checked usage record")
        case _                                         => Vector.empty
      }
      val authProblem = if (b.authTypes.isEmpty) Vector(s"brand '${b.id}' declares no auth type") else Vector.empty
      // HEL-514: an OAuth brand is oauth2-only with a pinned base URL, and oauth2 means a provider. HEL-2257: that holds for the kind that reads
      // through a Connector (`rest_api`); a brand whose own kind holds the grant must not name a provider.
      val viaConnector = b.kind == "rest_api"
      val oauthOnly    = viaConnector && b.authTypes == Vector(Auth.OAuth2)
      val oauthProblem = (b.oauthProvider, oauthOnly) match {
        case (Some(_), _) if !viaConnector => Vector(s"brand '${b.id}' of kind '${b.kind}' must not name an oauthProvider")
        case (Some(_), false) => Vector(s"brand '${b.id}' has an oauthProvider but its auth types are not exactly oauth2")
        case (None, true)     => Vector(s"brand '${b.id}' is oauth2 but names no oauthProvider")
        case (Some(_), true) if b.defaultBaseUrl.isEmpty => Vector(s"brand '${b.id}' has an oauthProvider but no pinned base URL")
        case _                => Vector.empty
      }
      kindProblem ++ logoProblem ++ authProblem ++ oauthProblem
    }
    dupes ++ perBrand
  }
}
