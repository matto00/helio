package com.helio.api.protocols.sources

import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.services.auth.SecretRedaction
import spray.json._

// HEL-1983: the data-source response ADT (`DataSourceResponse`, its cases and companion) and the delete-conflict/reference responses,
// moved verbatim from `DataSourceProtocol.scala` (same package: no import-site change); every implicit format
// for these types stays in the protocol trait of that file.

//
// CS2c-2 evolves the wire shape to a discriminated union over `type`. Each
// subtype emits its own typed `config` payload (DatasetSource has no `config`
// field). The `DataSourceResponse` ADT mirrors the domain ADT; conversion is
// 1:1 with no `convertTo[X]` at consumer sites.

/** HEL-987 design.md Decision 3/3a: `DELETE /api/data-sources/:id`'s structured 409 body --
 *  the four teardown-compatible fields (`resourceKind`/`resourceId`/`resourceName`/`reason`,
 *  matching `TeardownConflictResponse`'s shape) plus `message`, set to the same text as `reason`
 *  so a generic client reading `error.response.data.message` (the MCP tool whose failure filed this
 *  ticket; the frontend notice composes its own copy from the structured fields and uses `message` only as
 *  an older-server fallback) still gets something useful. */
// HEL-1252: `panels` is additive -- the visible form panels bound to the source; the hidden counts are counts only.
final case class DataSourceDeleteConflictResponse(
    resourceKind: String,
    resourceId: String,
    resourceName: String,
    reason: String,
    message: String,
    pipelines: Vector[DataSourceDeleteConflictPipelineResponse] = Vector.empty,
    panels: Vector[DataSourceDeleteConflictPanelResponse] = Vector.empty,
    hiddenPipelineCount: Int = 0,
    hiddenPanelCount: Int = 0
)

/** HEL-989: one referencing pipeline the caller may see, named in the delete-conflict body. HEL-1252 adds
 *  `references` (the kinds it holds: root, join, lookup, union, upsertTarget). */
final case class DataSourceDeleteConflictPipelineResponse(id: String, name: String, references: Vector[String])

/** HEL-1252: one form panel bound to the source whose dashboard the caller may see. */
final case class DataSourceDeleteConflictPanelResponse(id: String, title: String, dashboardId: String, dashboardName: String)

/** HEL-1258: one source's entry in `GET /api/data-sources/references` -- the same visible-named / hidden-counted
 *  vocabulary as the delete 409 body. Only sources with at least one reference are listed. */
final case class DataSourceReferenceSummaryResponse(
    sourceId: String,
    pipelines: Vector[DataSourceDeleteConflictPipelineResponse],
    panels: Vector[DataSourceDeleteConflictPanelResponse],
    hiddenPipelineCount: Int,
    hiddenPanelCount: Int
)

/** HEL-1258: `GET /api/data-sources/references` body. */
final case class DataSourceReferencesResponse(items: Vector[DataSourceReferenceSummaryResponse])

sealed trait DataSourceResponse {
  def id: String
  def name: String
  def createdAt: String
  def updatedAt: String
  /** Wire discriminator — emitted as the `"type"` JSON field by the
   *  discriminated-union formatter. Declared as `def` (not `val`) on the
   *  trait so concrete case classes don't introduce an extra constructor
   *  parameter that confuses the spray-json macro. */
  def `type`: String
  /** HEL-366: optional free-form grouping tag, set only at create time. */
  def tag: Option[String]
  /** HEL-909: the source's inferred schema, moved onto the source payload
   *  itself now that the standalone DataType concept is retired. */
  def inferredSchema: Vector[InferredFieldResponse]
}

final case class CsvSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: CsvSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Csv
}

/** HEL-1901: a REST source's paged-read warning. `message` is composed when read, never stored. */
final case class PagingWarningResponse(reason: String, message: String, observedAt: String)

final case class RestSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: RestApiConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty,
    // HEL-1901: present only while the last conclusive paged read stopped early.
    pagingWarning: Option[PagingWarningResponse] = None
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.RestApi
}

final case class SqlSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: SqlSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Sql
}

/** HEL-527: `config` is the redacted projection: `clientEmail` and `hasServiceAccountKey`, never the key or its credential id. */
final case class BigQuerySourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: BigQuerySourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.BigQuery
}

/** HEL-564: `config` is the redacted projection: `clientEmail` and `hasServiceAccountKey`, never the key or its credential id. */
final case class GcsSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: GcsSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Gcs
}

/** HEL-542: `config` is the redacted projection: `hasPrivateKey` and the key's fingerprint, never the key or its credential id. */
final case class SnowflakeSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: SnowflakeSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Snowflake
}

/** HEL-568: `config` is the redacted projection: `hasAccessKey`, never the access key id, the secret or their credential id. */
final case class S3SourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: S3SourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.S3
}

/** HEL-604: a push source. Its config holds no secret; the ingest token is never part of a source response. */
final case class WebhookSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: WebhookSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Webhook
}

/** HEL-2257: `config` carries the dataset and the channel recorded at create; no credential exists on the source. */
final case class TwitchSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: TwitchSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Twitch
}

final case class StaticSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Dataset
}

final case class TextSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: TextSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Text
}

final case class PdfSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: PdfSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Pdf
}

final case class ImageSourceResponse(
    id: String,
    name: String,
    createdAt: String,
    updatedAt: String,
    config: ImageSourceConfigPayload,
    tag: Option[String] = None,
    inferredSchema: Vector[InferredFieldResponse] = Vector.empty
) extends DataSourceResponse {
  def `type`: String = DataSourceKind.Image
}


object DataSourceResponse {
  /** Project the domain ADT into the discriminated-union wire response.
   *
   *  **Credential redaction**: REST auth tokens and SQL passwords are stripped
   *  before serialization. The `rest-api-connector` and `data-source-acl`
   *  specs require that credentials never appear in API responses; the
   *  CS2c-2 wire-shape evolution preserves that invariant by zeroing the
   *  sensitive fields here. Existing pre-CS2c-2 behaviour was to omit
   *  `config` entirely — now we surface a non-credential subset (URL, method,
   *  query, dialect, etc.) which the UI needs for previews and editing.
   *
   *  HEL-2239 D1: `columns` is the source's column list, REQUIRED so every response site says where it comes from: a source read from storage carries none,
   *  one that this request wrote carries the written list. */
  def fromDomain(ds: DataSource, columns: Vector[SchemaField]): DataSourceResponse = ds match {
    case c: CsvSource =>
      CsvSourceResponse(
        id        = c.id.value,
        name      = c.name,
        createdAt = c.createdAt.toString,
        updatedAt = c.updatedAt.toString,
        config    = CsvSourceConfigPayload(c.config.path, c.config.sourceUrl),
        tag       = c.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = true)
      )
    case r: RestSource =>
      RestSourceResponse(
        id        = r.id.value,
        name      = r.name,
        createdAt = r.createdAt.toString,
        updatedAt = r.updatedAt.toString,
        config    = SecretRedaction.redact(RestApiConfigPayload.fromDomain(r.config)),
        tag       = r.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false),
        pagingWarning  = r.pagingWarning.map(w => PagingWarningResponse(w.stop.reason, w.stop.message, w.observedAt.toString))
      )
    case s: SqlSource =>
      SqlSourceResponse(
        id        = s.id.value,
        name      = s.name,
        createdAt = s.createdAt.toString,
        updatedAt = s.updatedAt.toString,
        config    = SecretRedaction.redact(SqlSourceConfigPayload.fromDomain(s.config)),
        tag       = s.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case b: BigQuerySource =>
      BigQuerySourceResponse(
        id        = b.id.value,
        name      = b.name,
        createdAt = b.createdAt.toString,
        updatedAt = b.updatedAt.toString,
        config    = SecretRedaction.redact(BigQuerySourceConfigPayload.fromDomain(b.config)),
        tag       = b.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case g: GcsSource =>
      GcsSourceResponse(
        id        = g.id.value,
        name      = g.name,
        createdAt = g.createdAt.toString,
        updatedAt = g.updatedAt.toString,
        config    = SecretRedaction.redact(GcsSourceConfigPayload.fromDomain(g.config)),
        tag       = g.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case x: S3Source =>
      S3SourceResponse(
        id        = x.id.value,
        name      = x.name,
        createdAt = x.createdAt.toString,
        updatedAt = x.updatedAt.toString,
        config    = SecretRedaction.redact(S3SourceConfigPayload.fromDomain(x.config)),
        tag       = x.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case f: SnowflakeSource =>
      SnowflakeSourceResponse(
        id        = f.id.value,
        name      = f.name,
        createdAt = f.createdAt.toString,
        updatedAt = f.updatedAt.toString,
        config    = SecretRedaction.redact(SnowflakeSourceConfigPayload.fromDomain(f.config)),
        tag       = f.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case w: WebhookSource =>
      WebhookSourceResponse(
        id        = w.id.value,
        name      = w.name,
        createdAt = w.createdAt.toString,
        updatedAt = w.updatedAt.toString,
        config    = WebhookSourceConfigPayload.fromDomain(w.config),
        tag       = w.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case t: TwitchSource =>
      TwitchSourceResponse(
        id        = t.id.value,
        name      = t.name,
        createdAt = t.createdAt.toString,
        updatedAt = t.updatedAt.toString,
        config    = TwitchSourceConfigPayload.fromDomain(t.config),
        tag       = t.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case s: DatasetSource =>
      StaticSourceResponse(
        id        = s.id.value,
        name      = s.name,
        createdAt = s.createdAt.toString,
        updatedAt = s.updatedAt.toString,
        tag       = s.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case t: TextSource =>
      TextSourceResponse(
        id        = t.id.value,
        name      = t.name,
        createdAt = t.createdAt.toString,
        updatedAt = t.updatedAt.toString,
        config    = TextSourceConfigPayload(t.config.path, t.config.sourceUrl),
        tag       = t.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case p: PdfSource =>
      PdfSourceResponse(
        id        = p.id.value,
        name      = p.name,
        createdAt = p.createdAt.toString,
        updatedAt = p.updatedAt.toString,
        config    = PdfSourceConfigPayload(p.config.path, p.config.sourceUrl),
        tag       = p.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
    case i: ImageSource =>
      ImageSourceResponse(
        id        = i.id.value,
        name      = i.name,
        createdAt = i.createdAt.toString,
        updatedAt = i.updatedAt.toString,
        config    = ImageSourceConfigPayload(i.config.path, i.config.sourceUrl),
        tag       = i.tag,
        inferredSchema = InferredFieldResponse.fromDomain(columns, legacyNullable = false)
      )
  }
}
