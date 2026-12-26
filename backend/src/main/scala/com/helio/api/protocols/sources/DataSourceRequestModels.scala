package com.helio.api.protocols.sources

import com.helio.domain.model._
import com.helio.domain.engine.SchemaField
import com.helio.services.sources.{RowListResult, RowMutationResult, RowWriteResult}
import spray.json._

// HEL-1983: the create/infer/preview, row and dataset-schema request and response case classes,
// moved verbatim from `DataSourceProtocol.scala` (same package: no import-site change); every implicit format
// for these types stays in the protocol trait of that file.

final case class DataSourcesResponse(items: Vector[DataSourceResponse])
final case class UpdateDataSourceRequest(name: Option[String])
final case class CsvPreviewResponse(headers: Vector[String], rows: Vector[Vector[String]])

/** `GET /api/data-sources/csv-limits`: the backend's CSV caps, so clients derive their pre-checks from the
 *  one source of truth ([[com.helio.services.sources.CsvLimits]]) instead of hard-coding a copy. */
final case class CsvLimitsResponse(maxBytes: Long, maxRows: Long, maxCells: Long)
/** `newestObject` (HEL-587): set only for the preview of a `newest` object source, which its owner alone may ask for; omitted when `None`. */
final case class PreviewSourceResponse(
    rows: Vector[JsValue],
    evaluationErrors: Vector[String] = Vector.empty,
    newestObject: Option[NewestObjectResponse] = None
)

/** The object a preview read, and when its content was written (ISO 8601, UTC). */
final case class NewestObjectResponse(key: String, writtenAt: String)


final case class CsvSourceConfigPayload(path: String, sourceUrl: Option[String] = None)
final case class CsvSourceUrlConfigPayload(url: String)
final case class CsvSourceUrlRequest(name: String, `type`: String, config: CsvSourceUrlConfigPayload, tag: Option[String] = None)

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
 *  `SourceReadLimits.DefaultRowCap` or the source's own `rowCap` -- that a run over this source will be truncated. Not a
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
    fields.map(of(_, legacyNullable))

  /** One entry of [[fromDomain]], for a writer that emits a list element by element. */
  def of(f: SchemaField, legacyNullable: Boolean): InferredFieldResponse =
    InferredFieldResponse(f.name, f.name, f.`type`, nullable = f.nullable.getOrElse(legacyNullable))
}
/** `pagingNotice` (HEL-1013): set when an unconfigured REST response looks paged; omitted when `None`. `readNotice` (HEL-583): set on `/infer` of
 *  a prefix or glob source whose read left rows or objects out; omitted when `None`. */
final case class InferredSchemaResponse(fields: Vector[InferredFieldResponse], pagingNotice: Option[String] = None, readNotice: Option[String] = None)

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
        RowResponseRow(r.id, r.seq, r.updatedAt.toString, r.data.parseJson(StoredJson.ParserSettings).asInstanceOf[JsArray].elements)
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
