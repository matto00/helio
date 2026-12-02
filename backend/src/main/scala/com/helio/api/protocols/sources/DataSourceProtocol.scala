package com.helio.api.protocols.sources

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.api.protocols.pipelines.{CostReasonResponse, PipelineAnalyzeProtocol}
import com.helio.domain.connectors.RestPagination
import com.helio.domain.model._
import com.helio.domain.engine.SchemaField
import com.helio.services.auth.{HasSecrets, SecretField, SecretRedaction}
import com.helio.services.pipelines.EvaluatedPipeline
import com.helio.services.sources.{RowListResult, RowMutationResult, RowWriteResult}
import spray.json._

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

final case class DataSourcesResponse(items: Vector[DataSourceResponse])
final case class UpdateDataSourceRequest(name: Option[String])
final case class CsvPreviewResponse(headers: Vector[String], rows: Vector[Vector[String]])

/** `GET /api/data-sources/csv-limits`: the backend's CSV caps, so clients derive their pre-checks from the
 *  one source of truth ([[com.helio.services.sources.CsvLimits]]) instead of hard-coding a copy. */
final case class CsvLimitsResponse(maxBytes: Long, maxRows: Long, maxCells: Long)
final case class PreviewSourceResponse(
    rows: Vector[JsValue],
    evaluationErrors: Vector[String] = Vector.empty
)


final case class CsvSourceConfigPayload(path: String, sourceUrl: Option[String] = None)
final case class CsvSourceUrlConfigPayload(url: String)
final case class CsvSourceUrlRequest(name: String, `type`: String, config: CsvSourceUrlConfigPayload, tag: Option[String] = None)

final case class SqlSourceConfigPayload(
    dialect: String,
    host: String,
    port: Int,
    database: String,
    user: String,
    password: String,
    query: String
)

final case class RestApiAuthPayload(
    `type`: String,
    token: Option[String],
    name: Option[String],
    value: Option[String],
    in: Option[String]
)

/** HEL-822: wire shape carries BOTH halves of design.md Decision 1's dual-support —
 *  `connectorId` (the new path) OR `url` (the legacy bare-URL path), as sibling `Option`
 *  fields; exactly one must be present (`RestApiConfigPayload.toDomain` enforces this).
 *  `auth` is retained here ONLY so a request that still carries it can be detected and
 *  rejected (400) — it is never populated by `fromDomain`/never round-tripped into a
 *  response; auth material lives entirely on the referenced Connector now. */
final case class RestApiConfigPayload(
    connectorId: Option[String] = None,
    url: Option[String] = None,
    endpoint: Option[String] = None,
    method: Option[String] = None,
    queryParams: Option[QueryParams] = None,
    headers: Option[Map[String, String]] = None,
    body: Option[String] = None,
    bodyContentType: Option[String] = None,
    rootSelector: Option[String] = None,
    auth: Option[JsValue] = None,
    // HEL-823: `Option[Map[String,String]] = None`, NOT a bare `Map` with a Scala default —
    // spray-json 1.3.6 never consults case-class defaults, only `Option` tolerates a missing
    // field (design.md Decision 2a). Every pre-existing stored config blob lacks this key.
    // NOT secret storage — round-trips unredacted on every read (`hasSecrets` below declares no
    // secret fields); never put a credential here, it belongs on the Connector.
    parameters: Option[Map[String, String]] = None,
    // HEL-1013: the raw paging config, validated by `RestApiConfigPayload.toDomain` / `validatePagination`.
    pagination: Option[JsValue] = None
)

final case class TextSourceConfigPayload(path: String, sourceUrl: Option[String])
final case class TextSourceUrlConfigPayload(url: String)
final case class TextSourceUrlRequest(name: String, `type`: String, config: TextSourceUrlConfigPayload, tag: Option[String] = None)

final case class PdfSourceConfigPayload(path: String, sourceUrl: Option[String])
final case class PdfSourceUrlConfigPayload(url: String)
final case class PdfSourceUrlRequest(name: String, `type`: String, config: PdfSourceUrlConfigPayload, tag: Option[String] = None)

final case class ImageSourceConfigPayload(path: String, sourceUrl: Option[String])
final case class ImageSourceUrlConfigPayload(url: String)
final case class ImageSourceUrlRequest(name: String, `type`: String, config: ImageSourceUrlConfigPayload, tag: Option[String] = None)

final case class FieldOverridePayload(name: String, displayName: String, dataType: String)
final case class CreateSourceRequest(
    name: String,
    `type`: String,
    config: RestApiConfigPayload,
    fieldOverrides: Option[Vector[FieldOverridePayload]]
)
/** `rowCapNotice` (HEL-861, design D6): a forward-looking advisory -- populated when the
 *  connector's inference measured a true row total AND that total exceeds
 *  `InProcessPipelineEngine.MaxRunRows` -- that a run over this source will be truncated. Not a
 *  report that creation itself applied a cap (it does not; create-time caps are much smaller and
 *  distinct). `None` when the total is unknown (SQL) or under the cap. */
final case class CreateSourceResponse(
    source: DataSourceResponse,
    inferredSchema: Option[InferredSchemaResponse],
    fetchError: Option[String],
    rowCapNotice: Option[String] = None
)

/** HEL-904: moved from the retired `DataTypeProtocol` — a source's schema-inference response has
 *  no dependency on the companion `DataType` concept and belongs with the rest of this file's
 *  source-facing wire shapes. */
final case class InferredFieldResponse(name: String, displayName: String, dataType: String, nullable: Boolean)
object InferredFieldResponse {
  /** HEL-909: projects a source's raw `SchemaField`s into the richer response shape --
   *  `displayName` defaults to `name`. HEL-1424: a recorded `nullable` always wins; a field
   *  without one reads `legacyNullable`, which is per source kind (CSV `true`, every other kind
   *  `false`, i.e. exactly what those kinds reported before). */
  def fromDomain(fields: Vector[SchemaField], legacyNullable: Boolean): Vector[InferredFieldResponse] =
    fields.map(f => InferredFieldResponse(f.name, f.name, f.`type`, nullable = f.nullable.getOrElse(legacyNullable)))
}
/** `pagingNotice` (HEL-1013): set when an unconfigured REST response looks paged; omitted when `None`. */
final case class InferredSchemaResponse(fields: Vector[InferredFieldResponse], pagingNotice: Option[String] = None)

final case class SqlCreateSourceRequest(name: String, `type`: String, config: SqlSourceConfigPayload)
final case class SqlInferRequest(`type`: String, config: SqlSourceConfigPayload)

/** Response body for `POST /api/sources/test` (HEL-480). `error` is `None` on success and omitted
 *  from the wire entirely by spray-json (not `null`) — callers must not assume the key is always
 *  present. Carries no field derived from the request's `config` beyond this curated message. */
final case class TestConnectionResponse(ok: Boolean, error: Option[String])


/** `required`/`default` (HEL-1076 design.md Decision 6): absent on the wire defaults to
 *  `false`/`None` — spray-json's `jsonFormat4` reads a missing `Option`-typed key as `None`
 *  natively, matching the same absent-vs-null normalization pattern used elsewhere for
 *  `Option`-typed wire fields. */
final case class StaticColumnPayload(
    name:     String,
    `type`:   String,
    required: Option[Boolean] = None,
    default:  Option[JsValue] = None
)
final case class StaticDataPayload(columns: Vector[StaticColumnPayload], rows: Vector[Vector[JsValue]])

/** HEL-1077 design.md D6: request body for both `POST` (append) and `PUT` (replace)
 *  `/api/data-sources/:id/rows` -- positional row arrays, never object-keyed, exactly the shape
 *  `DatasetRowValidator`/`dataset_rows.data` already use. */
final case class RowWriteRequest(rows: Vector[Vector[JsValue]])

/** One affected row's `id`/`seq`/`updatedAt` -- `updatedAt` is per-ROW (not just the source's),
 *  since HEL-1078's precondition binds to the ROW's `updated_at` (design.md D6). */
final case class RowWriteRowResponse(id: String, seq: Long, updatedAt: String)

/** HEL-1096 (design.md D1): one downstream pipeline this write denied auto-run for, that the
 *  writing user has at least a viewer grant on -- an invisible denial never reaches this type at
 *  all (`AutoRunTriggerService.handleDenied` drops it before it's returned). `reasons` reuses the
 *  SAME `CostReasonResponse` wire shape `costVerdict.reasons` already carries on the analyze
 *  response (`pipeline-analyze-api`), so the frontend's deny-copy mapping (design.md D6) has one
 *  shape to key off regardless of which surface it's rendering. `canRun` mirrors
 *  `POST /api/pipelines/:id/run`'s own owner-or-editor-grantee check. */
final case class DeniedPipelineResponse(
    pipelineId: String,
    name: String,
    reasons: Vector[CostReasonResponse],
    canRun: Boolean
)

object DeniedPipelineResponse {
  def fromDomain(d: EvaluatedPipeline.Denied): DeniedPipelineResponse =
    DeniedPipelineResponse(
      pipelineId = d.pipelineId.value,
      name       = d.name,
      reasons    = d.reasons.map(r => CostReasonResponse(r.code, r.detail, r.stepId)),
      canRun     = d.canRun
    )
}

/** Response body for both row-write routes: the affected rows (append: newly appended only;
 *  replace: the full new set) plus the source's resulting `updatedAt`. `deniedPipelines`
 *  (HEL-1096) is empty on the wire (an empty JSON array, never omitted -- unlike this file's
 *  `Option`-typed fields) when nothing was denied or every denial was invisible to the writer. */
final case class RowWriteResponse(rows: Vector[RowWriteRowResponse], updatedAt: String, deniedPipelines: Vector[DeniedPipelineResponse])

object RowWriteResponse {
  def fromDomain(result: RowWriteResult): RowWriteResponse =
    RowWriteResponse(
      rows            = result.rows.map(r => RowWriteRowResponse(r.id, r.seq, r.updatedAt.toString)),
      updatedAt       = result.source.updatedAt.toString,
      deniedPipelines = result.deniedPipelines.map(DeniedPipelineResponse.fromDomain)
    )
}

/** HEL-1078 design.md D2: request body for `PATCH /api/data-sources/:id/rows/:rowId` -- `data` is
 *  the row's complete new value (positional, same length/order as the declared schema), never a
 *  partial/sparse update. */
final case class RowPatchRequest(updatedAt: String, data: Vector[JsValue])

/** HEL-1078 design.md D8: the single edited row (INCLUDING its full post-write `data`, unlike
 *  `RowWriteRowResponse` which deliberately omits it per HEL-1077 D6) plus the source-level
 *  `updatedAt` -- a new type, not a reuse of `RowWriteResponse`, since that type wraps a `rows`
 *  array and was never meant to carry per-row `data`. */
final case class RowResponse(row: RowResponseRow, sourceUpdatedAt: String, deniedPipelines: Vector[DeniedPipelineResponse])
final case class RowResponseRow(id: String, seq: Long, updatedAt: String, data: Vector[JsValue])

object RowResponse {
  def fromDomain(result: RowMutationResult): RowResponse =
    RowResponse(
      row             = RowResponseRow(result.rowId, result.seq, result.rowUpdatedAt.toString, result.data),
      sourceUpdatedAt = result.source.updatedAt.toString,
      deniedPipelines = result.deniedPipelines.map(DeniedPipelineResponse.fromDomain)
    )
}
/** HEL-1121 design.md D4/D2: response body for `GET /api/data-sources/:id/rows` -- each row
 *  reuses the EXISTING `RowResponseRow` type verbatim (D4, never a new per-row type), ordered by
 *  ascending `seq`. `nextCursor` is genuinely ABSENT (never a JSON `null`) at the end of the row
 *  set -- spray-json's default `Option` handling for `jsonFormat3` already omits a `None` field
 *  from the serialized object entirely (D2, AC #5). `total` is the source's full row count as of
 *  this request (D7). */
final case class RowListResponse(rows: Vector[RowResponseRow], nextCursor: Option[Long], total: Int)

object RowListResponse {
  def fromDomain(result: RowListResult): RowListResponse =
    RowListResponse(
      rows = result.rows.map(r =>
        RowResponseRow(r.id, r.seq, r.updatedAt.toString, r.data.parseJson.asInstanceOf[JsArray].elements)
      ),
      nextCursor = result.nextCursor,
      total      = result.total
    )
}

/** HEL-1122 design.md Decision 1: `GET /api/data-sources/:id/schema`'s response shape -- mirrors
 *  `DatasetFieldDeclaration` field-for-field. `default` is `Option[JsValue]`, hand-written (not
 *  `jsonFormat4`) so a `None` default is genuinely ABSENT from the wire object rather than a JSON
 *  `null` (the same absent-vs-null discipline `DatasetFieldDeclaration`'s own format already
 *  uses); `required` is always written, even when `false` -- never behind an `Option`. */
final case class DatasetFieldResponse(name: String, `type`: String, required: Boolean, default: Option[JsValue])
final case class DatasetSchemaResponse(fields: Vector[DatasetFieldResponse])

object DatasetFieldResponse {
  def fromDomain(f: DatasetFieldDeclaration): DatasetFieldResponse =
    DatasetFieldResponse(f.name, DataFieldType.asString(f.fieldType), f.required, f.default)
}

/** HEL-1095 design.md D2: `GET /api/data-sources/:id/rows/aggregate`'s response shape -- `field`
 *  and `op` echo the request's own query parameters (so a caller need not thread them through
 *  separately) and `value` is the computed aggregate, `sum(delta)` at present (only `op=sum` is
 *  supported -- see `dataset-field-aggregate` spec.md). */
final case class FieldAggregateResponse(field: String, op: String, value: BigDecimal)

/** HEL-1124 design.md Decision 3: wire shape for one field edit in `PATCH
 *  /api/data-sources/:id/schema`'s request. `previousName` identifies a rename (`None` for an
 *  added field or an unrenamed kept field); `default` uses the `Option[Option[JsValue]]` idiom
 *  (HEL-1076 design.md Decision 2) -- outer `None` = "no default supplied in this request",
 *  `Some(None)` = an explicit JSON `null` default, `Some(Some(v))` = a default value `v`. */
final case class DatasetFieldDeclarationPayload(
    name:         String,
    previousName: Option[String] = None,
    `type`:       String,
    required:     Option[Boolean] = None,
    default:      Option[Option[JsValue]] = None
)

/** HEL-1124 design.md Decision 1: full-replacement request body. `confirmDrop` is the explicit,
 *  request-level opt-in required to drop a field with existing data (design.md Decision 2). */
final case class UpdateDatasetSchemaRequest(fields: Vector[DatasetFieldDeclarationPayload], confirmDrop: Boolean = false)

/** One rejected field's name and human-readable reason -- design.md Decision 6, mirroring
 *  `DataSourceDeleteConflict`'s precedent of a structured, named 409 body. */
final case class SchemaFieldRejection(name: String, reason: String)

/** `409` body for `PATCH /api/data-sources/:id/schema` -- design.md Decision 6. */
final case class SchemaUpdateConflictResponse(rejectedFields: Vector[SchemaFieldRejection], message: String)

/** `200` body for `PATCH /api/data-sources/:id/schema` -- design.md Decision 6: a NEW, DISTINCT
 *  type from the shipped `DatasetSchemaResponse` (GET's response, left untouched by this
 *  ticket). `rowsMigrated` is defined operationally -- see design.md Decision 6. */
final case class DatasetSchemaUpdateResponse(fields: Vector[DatasetFieldResponse], rowsMigrated: Int)

final case class StaticDataSourceRequest(
    name: String,
    `type`: String,
    columns: Vector[StaticColumnPayload],
    rows: Vector[Vector[JsValue]],
    tag: Option[String] = None
)

object DataSourceResponse {
  /** Project the domain ADT into the discriminated-union wire response.
   *
   *  **Credential redaction**: REST auth tokens and SQL passwords are stripped
   *  before serialization. The `rest-api-connector` and `data-source-acl`
   *  specs require that credentials never appear in API responses; the
   *  CS2c-2 wire-shape evolution preserves that invariant by zeroing the
   *  sensitive fields here. Existing pre-CS2c-2 behaviour was to omit
   *  `config` entirely — now we surface a non-credential subset (URL, method,
   *  query, dialect, etc.) which the UI needs for previews and editing. */
  def fromDomain(ds: DataSource): DataSourceResponse = ds match {
    case c: CsvSource =>
      CsvSourceResponse(
        id        = c.id.value,
        name      = c.name,
        createdAt = c.createdAt.toString,
        updatedAt = c.updatedAt.toString,
        config    = CsvSourceConfigPayload(c.config.path, c.config.sourceUrl),
        tag       = c.tag,
        inferredSchema = InferredFieldResponse.fromDomain(c.inferredSchema, legacyNullable = true)
      )
    case r: RestSource =>
      RestSourceResponse(
        id        = r.id.value,
        name      = r.name,
        createdAt = r.createdAt.toString,
        updatedAt = r.updatedAt.toString,
        config    = SecretRedaction.redact(RestApiConfigPayload.fromDomain(r.config)),
        tag       = r.tag,
        inferredSchema = InferredFieldResponse.fromDomain(r.inferredSchema, legacyNullable = false),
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
        inferredSchema = InferredFieldResponse.fromDomain(s.inferredSchema, legacyNullable = false)
      )
    case s: DatasetSource =>
      StaticSourceResponse(
        id        = s.id.value,
        name      = s.name,
        createdAt = s.createdAt.toString,
        updatedAt = s.updatedAt.toString,
        tag       = s.tag,
        inferredSchema = InferredFieldResponse.fromDomain(s.inferredSchema, legacyNullable = false)
      )
    case t: TextSource =>
      TextSourceResponse(
        id        = t.id.value,
        name      = t.name,
        createdAt = t.createdAt.toString,
        updatedAt = t.updatedAt.toString,
        config    = TextSourceConfigPayload(t.config.path, t.config.sourceUrl),
        tag       = t.tag,
        inferredSchema = InferredFieldResponse.fromDomain(t.inferredSchema, legacyNullable = false)
      )
    case p: PdfSource =>
      PdfSourceResponse(
        id        = p.id.value,
        name      = p.name,
        createdAt = p.createdAt.toString,
        updatedAt = p.updatedAt.toString,
        config    = PdfSourceConfigPayload(p.config.path, p.config.sourceUrl),
        tag       = p.tag,
        inferredSchema = InferredFieldResponse.fromDomain(p.inferredSchema, legacyNullable = false)
      )
    case i: ImageSource =>
      ImageSourceResponse(
        id        = i.id.value,
        name      = i.name,
        createdAt = i.createdAt.toString,
        updatedAt = i.updatedAt.toString,
        config    = ImageSourceConfigPayload(i.config.path, i.config.sourceUrl),
        tag       = i.tag,
        inferredSchema = InferredFieldResponse.fromDomain(i.inferredSchema, legacyNullable = false)
      )
  }
}

object SqlSourceConfigPayload {
  def toDomain(p: SqlSourceConfigPayload): SqlSourceConfig =
    SqlSourceConfig(
      dialect  = p.dialect,
      host     = p.host,
      port     = p.port,
      database = p.database,
      user     = p.user,
      password = p.password,
      query    = p.query
    )

  def fromDomain(c: SqlSourceConfig): SqlSourceConfigPayload =
    SqlSourceConfigPayload(
      dialect  = c.dialect,
      host     = c.host,
      port     = c.port,
      database = c.database,
      user     = c.user,
      password = c.password,
      query    = c.query
    )

  /** Declares `password` as the one secret field on this payload — `get` returns `None` for an
   *  empty password (preserving the existing "no spurious redaction of an unset password"
   *  exemption) and `Some(value)` otherwise. */
  implicit val hasSecrets: HasSecrets[SqlSourceConfigPayload] = HasSecrets(
    Set(
      SecretField[SqlSourceConfigPayload](
        name = "password",
        get  = p => if (p.password.isEmpty) None else Some(p.password),
        set  = (p, v) => p.copy(password = v)
      )
    )
  )
}

object RestApiConfigPayload {

  /** Reserved `connectorId` values that can never arise from client input at this decode
   *  boundary (design.md Decision 1c revised, round-3 CR2/CR3 — task 2a.2a): the sentinels
   *  `DataSourceRepository.rowToDomain` synthesizes for an undecoded/malformed stored row.
   *  Rejecting them here closes the bypass structurally, not by convention. */
  val ReservedConnectorIds: Set[String] = Set("__unmigrated__", "__malformed__")

  /** Create/update path only (design.md Decision 1c revised — NOT used for `infer`/`test`,
   *  which resolve a bare `url` ephemerally instead, never through this method). Enforces:
   *  - a request carrying an `auth` field is rejected (400) — auth lives on the Connector now.
   *  - exactly one of `connectorId`/`url` must be present (the ambiguity guard, design.md
   *    Decision 1 revised).
   *  - a present `connectorId` is structurally validated (non-empty, not a reserved sentinel)
   *    before it ever reaches `findByIdOwned`.
   *
   *  A bare `url` (no `connectorId`) is intentionally NOT resolved here — this method has no
   *  repository/user access to synthesize the implicit Connector design.md Decision 1
   *  describes; callers needing that dual-support (`SourceService.createRest`,
   *  `PipelineProposalAnalyze.resolveInlineSourceSchema`) branch on `p.url` themselves before ever
   *  reaching this method's `connectorId`-only success path. */
  /** HEL-1013: a present `pagination` must parse; also called for infer/test requests, which never follow it. */
  def validatePagination(p: RestApiConfigPayload): Either[String, Option[RestPagination]] =
    p.pagination match {
      case None | Some(JsNull) => Right(None)
      case Some(json)          => RestPagination.parse(json).map(Some(_))
    }

  def toDomain(p: RestApiConfigPayload): Either[String, RestApiConfig] =
    if (p.auth.isDefined)
      Left("auth is not accepted on a REST source — auth lives on the referenced Connector")
    else
      (p.connectorId, p.url) match {
        case (Some(_), Some(_)) => Left("provide exactly one of connectorId or url")
        case (None, None)       => Left("Missing required fields: connectorId or url")
        case (None, Some(_))    => Left("legacy-url: caller must resolve the implicit Connector")
        case (Some(cidRaw), None) =>
          val cid = cidRaw.trim
          if (cid.isEmpty || ReservedConnectorIds.contains(cid))
            Left("Connector not found")
          else
            validatePagination(p).map(pagination =>
              RestApiConfig(
                connectorId = cid,
                endpoint    = p.endpoint.getOrElse(""),
                method      = p.method.getOrElse("GET"),
                queryParams     = p.queryParams.getOrElse(QueryParams.empty),
                headers         = p.headers.getOrElse(Map.empty),
                body            = p.body,
                bodyContentType = p.bodyContentType,
                rootSelector    = p.rootSelector,
                parameters      = p.parameters.getOrElse(Map.empty),
                pagination      = pagination
              )
            )
      }

  def fromDomain(c: RestApiConfig): RestApiConfigPayload =
    RestApiConfigPayload(
      connectorId     = Some(c.connectorId),
      url             = None,
      endpoint        = if (c.endpoint.isEmpty) None else Some(c.endpoint),
      method          = Some(c.method),
      queryParams     = if (c.queryParams.pairs.isEmpty) None else Some(c.queryParams),
      headers         = if (c.headers.isEmpty) None else Some(c.headers),
      body            = c.body,
      bodyContentType = c.bodyContentType,
      rootSelector    = c.rootSelector,
      auth            = None,
      parameters      = if (c.parameters.isEmpty) None else Some(c.parameters),
      pagination      = c.pagination.map(RestPagination.toJson)
    )

  /** No secret fields remain on this payload (HEL-822 task 1.5) — auth/credential material
   *  lives entirely on the referenced Connector, resolved separately via
   *  `ConnectorCredentialRepository.decryptForUse`, never echoed on a `DataSource` response.
   *  Kept (empty) rather than removed so `DataSourceResponse.fromDomain`'s
   *  `SecretRedaction.redact` call keeps compiling unchanged — a `HasSecrets[Config]` instance
   *  must exist in implicit scope for any redacted config type. */
  implicit val hasSecrets: HasSecrets[RestApiConfigPayload] = HasSecrets(Set.empty)
}

// `DataSourceConfigCodec` lives in `DataSourceConfigCodec.scala` — used by
// the repository to encode/decode the stored config JSON blob.

// HEL-1096: `DeniedPipelineResponse.reasons` reuses `CostReasonResponse` verbatim (the same wire
// shape `costVerdict.reasons` already carries on the analyze response) -- extending
// `PipelineAnalyzeProtocol` pulls in its ALREADY-DEFINED `costReasonResponseFormat` rather than
// this trait declaring a second, competing implicit for the same type (which would be ambiguous
// wherever both traits are mixed into `JsonProtocols`, e.g. `check-schema-drift`'s own consumers
// and every route that already imports both). Mirrors `PipelineProposalProtocol extends
// DataSourceProtocol`'s existing cross-package reuse precedent, just in the other direction.
trait DataSourceProtocol extends SprayJsonSupport with DefaultJsonProtocol with PipelineAnalyzeProtocol {

  // Declared BEFORE the conflict format: trait `val`s initialise in order, and the macro-derived
  // format captures this one at construction (a later declaration would capture null).
  implicit val dataSourceDeleteConflictPipelineResponseFormat: RootJsonFormat[DataSourceDeleteConflictPipelineResponse] =
    jsonFormat3(DataSourceDeleteConflictPipelineResponse.apply)
  implicit val dataSourceDeleteConflictPanelResponseFormat: RootJsonFormat[DataSourceDeleteConflictPanelResponse] =
    jsonFormat4(DataSourceDeleteConflictPanelResponse.apply)
  implicit val dataSourceDeleteConflictResponseFormat: RootJsonFormat[DataSourceDeleteConflictResponse] =
    jsonFormat9(DataSourceDeleteConflictResponse.apply)

  implicit val dataSourceReferenceSummaryResponseFormat: RootJsonFormat[DataSourceReferenceSummaryResponse] =
    jsonFormat5(DataSourceReferenceSummaryResponse.apply)
  implicit val dataSourceReferencesResponseFormat: RootJsonFormat[DataSourceReferencesResponse] =
    jsonFormat1(DataSourceReferencesResponse.apply)

  implicit val inferredFieldResponseFormat: RootJsonFormat[InferredFieldResponse]   = jsonFormat4(InferredFieldResponse.apply)
  implicit val inferredSchemaResponseFormat: RootJsonFormat[InferredSchemaResponse] = jsonFormat2(InferredSchemaResponse.apply)

  implicit val csvSourceConfigPayloadFormat: RootJsonFormat[CsvSourceConfigPayload]   = jsonFormat2(CsvSourceConfigPayload.apply)
  implicit val csvSourceUrlConfigPayloadFormat: RootJsonFormat[CsvSourceUrlConfigPayload] = jsonFormat1(CsvSourceUrlConfigPayload.apply)
  implicit val csvSourceUrlRequestFormat: RootJsonFormat[CsvSourceUrlRequest]             = jsonFormat4(CsvSourceUrlRequest.apply)
  implicit val sqlSourceConfigPayloadFormat: RootJsonFormat[SqlSourceConfigPayload]   = jsonFormat7(SqlSourceConfigPayload.apply)
  implicit val restApiAuthPayloadFormat: RootJsonFormat[RestApiAuthPayload]           = jsonFormat5(RestApiAuthPayload.apply)
  implicit val restApiConfigPayloadFormat: RootJsonFormat[RestApiConfigPayload]       = jsonFormat12(RestApiConfigPayload.apply)
  implicit val fieldOverridePayloadFormat: RootJsonFormat[FieldOverridePayload]       = jsonFormat3(FieldOverridePayload.apply)
  implicit val textSourceConfigPayloadFormat: RootJsonFormat[TextSourceConfigPayload]       = jsonFormat2(TextSourceConfigPayload.apply)
  implicit val textSourceUrlConfigPayloadFormat: RootJsonFormat[TextSourceUrlConfigPayload] = jsonFormat1(TextSourceUrlConfigPayload.apply)
  implicit val textSourceUrlRequestFormat: RootJsonFormat[TextSourceUrlRequest]             = jsonFormat4(TextSourceUrlRequest.apply)
  implicit val pdfSourceConfigPayloadFormat: RootJsonFormat[PdfSourceConfigPayload]         = jsonFormat2(PdfSourceConfigPayload.apply)
  implicit val pdfSourceUrlConfigPayloadFormat: RootJsonFormat[PdfSourceUrlConfigPayload]   = jsonFormat1(PdfSourceUrlConfigPayload.apply)
  implicit val pdfSourceUrlRequestFormat: RootJsonFormat[PdfSourceUrlRequest]               = jsonFormat4(PdfSourceUrlRequest.apply)
  implicit val imageSourceConfigPayloadFormat: RootJsonFormat[ImageSourceConfigPayload]       = jsonFormat2(ImageSourceConfigPayload.apply)
  implicit val imageSourceUrlConfigPayloadFormat: RootJsonFormat[ImageSourceUrlConfigPayload] = jsonFormat1(ImageSourceUrlConfigPayload.apply)
  implicit val imageSourceUrlRequestFormat: RootJsonFormat[ImageSourceUrlRequest]             = jsonFormat4(ImageSourceUrlRequest.apply)

  // ── Per-subtype response formats (used only inside DataSourceResponseFormat) ─
  private val csvSourceResponseFormat: RootJsonFormat[CsvSourceResponse]       = jsonFormat7(CsvSourceResponse.apply)
  private implicit val pagingWarningResponseFormat: RootJsonFormat[PagingWarningResponse] = jsonFormat3(PagingWarningResponse.apply)
  private val restSourceResponseFormat: RootJsonFormat[RestSourceResponse]     = jsonFormat8(RestSourceResponse.apply)
  private val sqlSourceResponseFormat: RootJsonFormat[SqlSourceResponse]       = jsonFormat7(SqlSourceResponse.apply)
  private val staticSourceResponseFormat: RootJsonFormat[StaticSourceResponse] = jsonFormat6(StaticSourceResponse.apply)
  private val textSourceResponseFormat: RootJsonFormat[TextSourceResponse]     = jsonFormat7(TextSourceResponse.apply)
  private val pdfSourceResponseFormat: RootJsonFormat[PdfSourceResponse]       = jsonFormat7(PdfSourceResponse.apply)
  private val imageSourceResponseFormat: RootJsonFormat[ImageSourceResponse]   = jsonFormat7(ImageSourceResponse.apply)

  /** Discriminated-union format for the [[DataSourceResponse]] ADT.
   *
   *  Each subtype's serialized form starts with `"type": "<kind>"` plus the
   *  common identity / timestamp fields, followed by the typed `config`
   *  payload (omitted for `dataset`). Inbound deserialization is the inverse
   *  of the write side and dispatches on the `type` field. */
  implicit object dataSourceResponseFormat extends RootJsonFormat[DataSourceResponse] {
    override def write(d: DataSourceResponse): JsValue = {
      val inner = d match {
        case c: CsvSourceResponse    => csvSourceResponseFormat.write(c).asJsObject
        case r: RestSourceResponse   => restSourceResponseFormat.write(r).asJsObject
        case s: SqlSourceResponse    => sqlSourceResponseFormat.write(s).asJsObject
        case s: StaticSourceResponse => staticSourceResponseFormat.write(s).asJsObject
        case t: TextSourceResponse   => textSourceResponseFormat.write(t).asJsObject
        case p: PdfSourceResponse    => pdfSourceResponseFormat.write(p).asJsObject
        case i: ImageSourceResponse  => imageSourceResponseFormat.write(i).asJsObject
      }
      JsObject(inner.fields + ("type" -> JsString(d.`type`)))
    }

    override def read(json: JsValue): DataSourceResponse = json.asJsObject.fields.get("type") match {
      case Some(JsString(DataSourceKind.Csv))     => csvSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.RestApi)) => restSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Sql))     => sqlSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Static | DataSourceKind.Dataset)) => staticSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Text))    => textSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Pdf))     => pdfSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Image))   => imageSourceResponseFormat.read(json)
      case Some(other)                            => curatedDecodeError("Unknown DataSource type")
      case None                                   => curatedDecodeError("Missing 'type' discriminator on DataSource")
    }
  }

  implicit val dataSourcesResponseFormat: RootJsonFormat[DataSourcesResponse]         = jsonFormat1(DataSourcesResponse.apply)
  implicit val updateDataSourceRequestFormat: RootJsonFormat[UpdateDataSourceRequest] = jsonFormat1(UpdateDataSourceRequest.apply)
  implicit val csvPreviewResponseFormat: RootJsonFormat[CsvPreviewResponse]           = jsonFormat2(CsvPreviewResponse.apply)
  implicit val csvLimitsResponseFormat: RootJsonFormat[CsvLimitsResponse]             = jsonFormat3(CsvLimitsResponse.apply)
  implicit val previewSourceResponseFormat: RootJsonFormat[PreviewSourceResponse]     = jsonFormat2(PreviewSourceResponse.apply)

  implicit val sqlCreateSourceRequestFormat: RootJsonFormat[SqlCreateSourceRequest] = jsonFormat3(SqlCreateSourceRequest.apply)
  implicit val sqlInferRequestFormat: RootJsonFormat[SqlInferRequest]               = jsonFormat2(SqlInferRequest.apply)
  implicit val testConnectionResponseFormat: RootJsonFormat[TestConnectionResponse] = jsonFormat2(TestConnectionResponse.apply)

  implicit val createSourceRequestFormat: RootJsonFormat[CreateSourceRequest]   = jsonFormat4(CreateSourceRequest.apply)
  implicit val createSourceResponseFormat: RootJsonFormat[CreateSourceResponse] = jsonFormat4(CreateSourceResponse.apply)

  implicit val staticColumnPayloadFormat: RootJsonFormat[StaticColumnPayload]         = jsonFormat4(StaticColumnPayload.apply)
  implicit val staticDataPayloadFormat: RootJsonFormat[StaticDataPayload]             = jsonFormat2(StaticDataPayload.apply)
  implicit val staticDataSourceRequestFormat: RootJsonFormat[StaticDataSourceRequest] = jsonFormat5(StaticDataSourceRequest.apply)

  // HEL-1096: `costReasonResponseFormat` comes from the `PipelineAnalyzeProtocol` mixin (see this
  // trait's own doc) -- not redeclared here.
  implicit val deniedPipelineResponseFormat: RootJsonFormat[DeniedPipelineResponse] = jsonFormat4(DeniedPipelineResponse.apply)

  implicit val rowWriteRequestFormat: RootJsonFormat[RowWriteRequest]         = jsonFormat1(RowWriteRequest.apply)
  implicit val rowWriteRowResponseFormat: RootJsonFormat[RowWriteRowResponse] = jsonFormat3(RowWriteRowResponse.apply)
  implicit val rowWriteResponseFormat: RootJsonFormat[RowWriteResponse]       = jsonFormat3(RowWriteResponse.apply)

  implicit val rowPatchRequestFormat: RootJsonFormat[RowPatchRequest]     = jsonFormat2(RowPatchRequest.apply)
  implicit val rowResponseRowFormat: RootJsonFormat[RowResponseRow]       = jsonFormat4(RowResponseRow.apply)
  implicit val rowResponseFormat: RootJsonFormat[RowResponse]             = jsonFormat3(RowResponse.apply)
  implicit val rowListResponseFormat: RootJsonFormat[RowListResponse]     = jsonFormat3(RowListResponse.apply)

  /** HEL-1122 design.md Decision 1: hand-rolled (not `jsonFormat4`) so `write` omits the
   *  `default` key entirely when `None`, rather than emitting `"default": null` -- spray-json's
   *  generated `Option` formats already do this for `read` (missing key -> `None`), but the
   *  `write` side needs the same explicit `.map(...).toVector` construction `DatasetFieldDeclaration`'s
   *  own format uses, since a raw `jsonFormat4` would still serialize `None` as `JsNull` on write
   *  for a plain-`Option` field (spray-json only special-cases the READ direction natively). */
  implicit val datasetFieldResponseFormat: RootJsonFormat[DatasetFieldResponse] =
    new RootJsonFormat[DatasetFieldResponse] {
      override def write(f: DatasetFieldResponse): JsValue =
        JsObject(
          Vector(
            "name"     -> JsString(f.name),
            "type"     -> JsString(f.`type`),
            "required" -> JsBoolean(f.required)
          ) ++ f.default.map("default" -> _).toVector: _*
        )

      override def read(json: JsValue): DatasetFieldResponse = {
        val obj = json.asJsObject
        DatasetFieldResponse(
          name     = obj.fields("name").convertTo[String],
          `type`   = obj.fields("type").convertTo[String],
          required = obj.fields.get("required").exists(_.convertTo[Boolean]),
          default  = obj.fields.get("default").filterNot(_ == JsNull)
        )
      }
    }
  implicit val datasetSchemaResponseFormat: RootJsonFormat[DatasetSchemaResponse] = jsonFormat1(DatasetSchemaResponse.apply)

  // HEL-1095: `GET /api/data-sources/:id/rows/aggregate`'s response format -- `value` is a plain
  // `BigDecimal`, already covered by `DefaultJsonProtocol`'s built-in `BigDecimalJsonFormat`.
  implicit val fieldAggregateResponseFormat: RootJsonFormat[FieldAggregateResponse] = jsonFormat3(FieldAggregateResponse.apply)

  /** HEL-1124 design.md Decision 3: hand-rolled (not `jsonFormat5`) so `default`'s
   *  `Option[Option[JsValue]]` idiom round-trips correctly -- a raw `jsonFormat5` would read a
   *  present `"default": null` the same as an absent key (both `None`), losing the
   *  no-default-supplied vs. explicit-null distinction the wire idiom exists to carry. `write`
   *  mirrors `datasetFieldResponseFormat`: `default` is omitted entirely when not supplied,
   *  written as `null` when explicitly supplied-null, and as the value otherwise. */
  implicit val datasetFieldDeclarationPayloadFormat: RootJsonFormat[DatasetFieldDeclarationPayload] =
    new RootJsonFormat[DatasetFieldDeclarationPayload] {
      override def write(f: DatasetFieldDeclarationPayload): JsValue =
        JsObject(
          Vector(
            "name" -> JsString(f.name),
            "type" -> JsString(f.`type`)
          )
            ++ f.previousName.map("previousName" -> JsString(_)).toVector
            ++ f.required.map("required" -> JsBoolean(_)).toVector
            ++ f.default.map(d => "default" -> d.getOrElse(JsNull)).toVector: _*
        )

      override def read(json: JsValue): DatasetFieldDeclarationPayload = {
        val obj = json.asJsObject
        DatasetFieldDeclarationPayload(
          name         = obj.fields("name").convertTo[String],
          previousName = obj.fields.get("previousName").map(_.convertTo[String]),
          `type`       = obj.fields("type").convertTo[String],
          required     = obj.fields.get("required").map(_.convertTo[Boolean]),
          default      = obj.fields.get("default").map(v => if (v == JsNull) None else Some(v))
        )
      }
    }
  /** Hand-rolled (not `jsonFormat2`) -- `confirmDrop`'s `= false` case-class default is NOT
   *  honored by spray-json's generated formats for a non-`Option` field (only `Option` fields
   *  read a missing key as `None`); an omitted `confirmDrop` must default to `false`, not fail
   *  deserialization. */
  implicit val updateDatasetSchemaRequestFormat: RootJsonFormat[UpdateDatasetSchemaRequest] =
    new RootJsonFormat[UpdateDatasetSchemaRequest] {
      override def write(r: UpdateDatasetSchemaRequest): JsValue =
        JsObject("fields" -> r.fields.toJson, "confirmDrop" -> JsBoolean(r.confirmDrop))

      override def read(json: JsValue): UpdateDatasetSchemaRequest = {
        val obj = json.asJsObject
        UpdateDatasetSchemaRequest(
          fields      = obj.fields("fields").convertTo[Vector[DatasetFieldDeclarationPayload]],
          confirmDrop = obj.fields.get("confirmDrop").exists(_.convertTo[Boolean])
        )
      }
    }
  implicit val schemaFieldRejectionFormat: RootJsonFormat[SchemaFieldRejection] = jsonFormat2(SchemaFieldRejection.apply)
  implicit val schemaUpdateConflictResponseFormat: RootJsonFormat[SchemaUpdateConflictResponse] =
    jsonFormat2(SchemaUpdateConflictResponse.apply)
  implicit val datasetSchemaUpdateResponseFormat: RootJsonFormat[DatasetSchemaUpdateResponse] =
    jsonFormat2(DatasetSchemaUpdateResponse.apply)
}
