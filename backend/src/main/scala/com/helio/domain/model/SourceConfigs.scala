package com.helio.domain.model

import com.helio.domain.connectors.{RestPagination, RestRateLimit}
import org.apache.pekko.http.scaladsl.model.{ContentType, ContentTypes}

/** HEL-1864 D1: how a SQL source's connection is protected in transit. `Verify` (the default) requires TLS and verifies the server certificate and
 *  host; `Insecure` is the owner-only opt-out (encrypt when offered, never verify). Wire values `"verify"` / `"insecure"`. */
sealed trait SqlTlsMode {
  def wire: String

  /** HEL-2281: how much the mode protects, for comparing two modes. Abstract, so a new mode has to say. */
  def protection: Int
}

object SqlTlsMode {
  case object Verify   extends SqlTlsMode { val wire = "verify"; val protection = 1 }
  case object Insecure extends SqlTlsMode { val wire = "insecure"; val protection = 0 }

  def weakens(from: SqlTlsMode, to: SqlTlsMode): Boolean = to.protection < from.protection

  /** HEL-2281: an access token may not weaken TLS on a SQL source that keeps its password. The one rule for every config write and,
   *  HEL-2279 D8, for the check an edit connects for before it writes. */
  def refusedForToken(user: AuthenticatedUser, stored: SqlSourceConfig, wanted: SqlTlsMode): Boolean =
    user.tokenId.isDefined && stored.password.nonEmpty && weakens(stored.tlsMode, wanted)

  /** What a source with no `tlsMode` means (new sources, and a stored config lacking the key). The single place that says so. */
  val Default: SqlTlsMode = Verify

  def parse(value: String): Option[SqlTlsMode] = value match {
    case Verify.wire   => Some(Verify)
    case Insecure.wire => Some(Insecure)
    case _             => None
  }
}

/** The REST and SQL source configs, moved out of `model.scala` unchanged (HEL-1012 D8) so that file does not grow. */
final case class SqlSourceConfig(
    dialect: String,
    host: String,
    port: Int,
    database: String,
    user: String,
    password: String,
    query: String,
    // HEL-1012: per-source row cap; `None` is `SourceReadLimits.DefaultRowCap`. Range-checked at write and again at read time, never clamped.
    rowCap: Option[Int] = None,
    // HEL-1864: defaulted, so every positional call site keeps its meaning. An absent stored value is `Verify` (fail closed).
    tlsMode: SqlTlsMode = SqlTlsMode.Default,
    // HEL-2279 D1: [[WebhookSyncMode]]'s stored form, shared with webhook sources (absent = each run reads the whole query). `cursorColumn`
    // exists only in `incremental` mode. LAST fields, defaulted.
    syncMode: Option[String] = None,
    cursorColumn: Option[String] = None
) {
  def incremental: Boolean = syncMode.contains(WebhookSyncMode.Incremental)
}


/** HEL-527: a BigQuery source. Exactly one read mode: `query` (a read-only `SELECT`) or `dataset` + `table` (read with `tabledata.list`).
 *  The service-account key is NOT here: it is a `connector_credentials` row, linked by `credentialId` (never on the wire) and read
 *  back with the owner's id on every read. `clientEmail` is the key's non-secret identity, shown in the UI. `rowCap`: as `SqlSourceConfig`. */
final case class BigQuerySourceConfig(
    projectId: String,
    dataset: Option[String] = None,
    table: Option[String] = None,
    query: Option[String] = None,
    location: Option[String] = None,
    rowCap: Option[Int] = None,
    credentialId: ConnectorCredentialId,
    clientEmail: String
)

/** HEL-2257: `dataset` is a [[TwitchDataset]] id. `broadcasterId` and `channel` are filled by the server from the owner's grant at create: a read
 *  is refused when the grant is for another account. No credential is linked to the source. */
final case class TwitchSourceConfig(dataset: String, broadcasterId: String, channel: String)

/** HEL-568: one object (`bucket` + `objectKey`) of a user's own S3 or S3-compatible bucket, in `region`; `endpoint` (https, stored canonical) names an
 *  S3-compatible store (MinIO, R2) and is read path-style. The access key id and secret are one `connector_credentials` row linked by `credentialId`
 *  (never on the wire). `format`, `rowCap`: as `GcsSourceConfig`. */
final case class S3SourceConfig(
    bucket: String,
    objectKey: String,
    region: String,
    endpoint: Option[String] = None,
    format: Option[String] = None,
    rowCap: Option[Int] = None,
    credentialId: ConnectorCredentialId,
    objectMatch: Option[String] = None,
    // HEL-587: as `GcsSourceConfig.refreshMode`.
    refreshMode: Option[String] = None
)

/** HEL-542: one read-only query of a Snowflake account, signed in with a key pair. `account` is the identifier as typed (the request host comes
 *  from it); names are sent as typed. The private key is a `connector_credentials` row linked by `credentialId` (never on the wire);
 *  `keyFingerprint` is its public identity. `rowCap`: as `SqlSourceConfig`. No edit of the config is offered, so the key stays with its account. */
final case class SnowflakeSourceConfig(
    account: String,
    user: String,
    warehouse: String,
    role: String,
    query: String,
    database: Option[String] = None,
    schema: Option[String] = None,
    rowCap: Option[Int] = None,
    keyFingerprint: String = "",
    credentialId: ConnectorCredentialId
)

/** HEL-604: a source that receives rows. `rootSelector` picks the value of a delivered body that holds them; nothing is fetched.
 *  HEL-606: `syncMode` is [[WebhookSyncMode]]'s stored form (absent = each delivery replaces the rows).
 *  `service` (HEL-2271), fixed at create, names the signing service whose signature deliveries carry instead of an ingest token.
 *  `rowKey` and `skipRepeatedDeliveries` (HEL-609) exist only in `incremental` mode. */
final case class WebhookSourceConfig(rootSelector: Option[String] = None, syncMode: Option[String] = None, service: Option[String] = None,
                                     rowKey: Option[RowKey] = None, skipRepeatedDeliveries: Boolean = false) {
  def incremental: Boolean = syncMode.contains(WebhookSyncMode.Incremental)
}

/** HEL-564: one object (`bucket` + `objectKey`) of a user's own Cloud Storage bucket. `format` (`csv`, `json`, `ndjson`, `parquet`) is optional: the key's
 *  extension decides without it. The service-account key is a `connector_credentials` row linked by `credentialId` (never on the wire); `clientEmail`
 *  is its non-secret identity. `rowCap`: as `SqlSourceConfig`. */
final case class GcsSourceConfig(
    bucket: String,
    objectKey: String,
    format: Option[String] = None,
    rowCap: Option[Int] = None,
    credentialId: ConnectorCredentialId,
    clientEmail: String,
    // HEL-583: absent = the one object `objectKey`; `prefix` or `glob` = every matching object (`ObjectMatch`). Kept as stored, so an unknown
    // value fails validation on read instead of being read as one object.
    objectMatch: Option[String] = None,
    // HEL-587: absent (or `same`) = read the same objects again; `newest` = only the newest match (`ObjectRefreshMode`). Kept as stored too.
    refreshMode: Option[String] = None
)

/** HEL-822: `RestApiConfig` no longer carries a host or credential — both live on the
 *  referenced Connector (`connectorId`). `auth` is removed entirely (not defaulted, not
 *  left as a vestigial `Option`) so "no credential remains on the source" is enforced by
 *  the type itself. `endpoint` is joined onto the Connector's `baseUrl` at fetch time
 *  (`RestApiConnectorDriver.buildRequest`, design.md Decision 3) via a normalizing join.
 *  `headers` here are source-level and merge OVER the Connector's config-level defaults —
 *  source wins on key collision (design.md Decision 4). `body` is a structural placeholder
 *  for HEL-826 — carried through wire<->domain but not given request-body-shaping semantics
 *  by this ticket. `parameters` (HEL-823) holds source-level static template values resolved
 *  against `{{name}}` placeholders in `endpoint`/`queryParams`/`headers`/`body` by
 *  `TemplateInterpolator`; never merged with the Connector's decrypted credential
 *  (design.md Decision 4). NOT secret storage — stored as plaintext in `data_sources.config`
 *  JSONB and echoed back unredacted on read (`RestApiConfigPayload.hasSecrets` declares no
 *  secret fields); credentials belong on the Connector, never in `parameters`. */
final case class RestApiConfig(
    connectorId: String,
    endpoint: String = "",
    method: String = "GET",
    queryParams: QueryParams = QueryParams.empty,
    headers: Map[String, String] = Map.empty,
    body: Option[String] = None,
    bodyContentType: Option[String] = None,
    rootSelector: Option[String] = None,
    parameters: Map[String, String] = Map.empty,
    // HEL-1013: how the source pages; `None` is today's single request.
    pagination: Option[RestPagination] = None,
    // HEL-597: how an engine read copes with a rate-limited API; `None` is the defaults (retry a 429, no throttle).
    rateLimit: Option[RestRateLimit] = None,
    // HEL-1012: per-source row cap and 2xx body limit; `None` is `SourceReadLimits.DefaultRowCap` and the server default. Range-checked at write and at read time.
    rowCap: Option[Int] = None,
    maxResponseBytes: Option[Long] = None,
    // HEL-504: how the value at `rootSelector` becomes row objects; `None` is today's behaviour (the rows as they are).
    rowShape: Option[RowShape] = None
)

object RestApiConfig {

  /** HEL-826 design.md Decision 3 — the safety guard for a body on a safe HTTP method.
   *  Called ONLY at the two request-issuing choke points (`buildResolvedRequest`,
   *  `buildEphemeralRequest`), plus belt-and-braces at create-time in `SourceService` —
   *  NEVER from `RestApiConfigPayload.toDomain`/`decodeRest` (decode-is-total invariant). */
  def rejectBodyOnSafeMethod(method: String, body: Option[String]): Either[String, Unit] =
    if (body.isDefined && Set("GET", "HEAD").contains(method.toUpperCase)) {
      Left(s"A request body cannot be sent with a $method request")
    } else {
      Right(())
    }

  /** HEL-826 design.md Decision 2/3 — the single place `bodyContentType` is parsed.
   *  Defaults to `application/json` when unset; an unparseable explicit value is a `Left`.
   *  Called ONLY at the two request-issuing choke points, never from `toDomain`. */
  def parseBodyContentType(bodyContentType: Option[String]): Either[String, ContentType] =
    bodyContentType match {
      case None      => Right(ContentTypes.`application/json`)
      case Some(raw) =>
        ContentType.parse(raw) match {
          case Right(ct)   => Right(ct)
          case Left(errors) =>
            Left(s"Invalid bodyContentType '$raw': ${errors.map(_.summary).mkString(", ")}")
        }
    }
}

/** HEL-822 design.md Decision 1c: a distinct, never-persisted carrier for a bare-`url`
 *  `infer`/`test` (or inline pipeline-proposal) request — used only as the in-memory
 *  argument to `RestApiConnectorDriver.fetchEphemeral`/`inferSchemaEphemeral`/
 *  `testConnectionEphemeral`. Never implements or extends `RestApiConfig`, never
 *  round-trips through `DataSourceConfigCodec`, never reachable from `ConnectorRepository`/
 *  `DataSourceRepository`. */
final case class EphemeralRestConfig(
    url: String,
    method: String = "GET",
    headers: Map[String, String] = Map.empty,
    body: Option[String] = None,
    bodyContentType: Option[String] = None,
    rootSelector: Option[String] = None,
    // HEL-1012: the validated per-source 2xx body limit of an infer/test/preview request.
    maxResponseBytes: Option[Long] = None
)
