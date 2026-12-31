package com.helio.api.protocols.sources

import com.helio.domain.json.CuratedDecode.{curatedDecodeError}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.api.protocols.pipelines.PipelineAnalyzeProtocol
import com.helio.domain.connectors.ConnectorRegistry
import com.helio.domain.model._
import com.helio.domain.engine.SchemaField
import com.helio.services.auth.SecretRedaction
import com.helio.services.sources.{RowListResult, RowMutationResult, RowWriteResult}
import spray.json._

// `DataSourceConfigCodec` lives in `DataSourceConfigCodec.scala` — used by
// the repository to encode/decode the stored config JSON blob.

// HEL-1096: `DeniedPipelineResponse.reasons` reuses `CostReasonResponse` verbatim (the same wire
// shape `costVerdict.reasons` already carries on the analyze response) -- extending
// `PipelineAnalyzeProtocol` pulls in its ALREADY-DEFINED `costReasonResponseFormat` rather than
// this trait declaring a second, competing implicit for the same type (which would be ambiguous
// wherever both traits are mixed into `JsonProtocols`, e.g. `check-schema-drift`'s own consumers
// and every route that already imports both). Mirrors `PipelineProposalProtocol extends
// DataSourceProtocol`'s existing cross-package reuse precedent, just in the other direction.
trait DataSourceProtocol extends SprayJsonSupport with DefaultJsonProtocol with NameKeyedMapFormat with PipelineAnalyzeProtocol {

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
  implicit val inferredSchemaResponseFormat: RootJsonFormat[InferredSchemaResponse] = jsonFormat3(InferredSchemaResponse.apply)

  implicit val csvSourceConfigPayloadFormat: RootJsonFormat[CsvSourceConfigPayload]   = jsonFormat2(CsvSourceConfigPayload.apply)
  implicit val csvSourceUrlConfigPayloadFormat: RootJsonFormat[CsvSourceUrlConfigPayload] = jsonFormat1(CsvSourceUrlConfigPayload.apply)
  implicit val csvSourceUrlRequestFormat: RootJsonFormat[CsvSourceUrlRequest]             = jsonFormat4(CsvSourceUrlRequest.apply)
  implicit val sqlSourceConfigPayloadFormat: RootJsonFormat[SqlSourceConfigPayload]   = jsonFormat11(SqlSourceConfigPayload.apply)
  implicit val bigQuerySourceConfigPayloadFormat: RootJsonFormat[BigQuerySourceConfigPayload] = jsonFormat9(BigQuerySourceConfigPayload.apply)
  implicit val bigQueryCreateSourceRequestFormat: RootJsonFormat[BigQueryCreateSourceRequest] = jsonFormat3(BigQueryCreateSourceRequest.apply)
  implicit val bigQueryInferRequestFormat: RootJsonFormat[BigQueryInferRequest] = jsonFormat2(BigQueryInferRequest.apply)
  implicit val gcsSourceConfigPayloadFormat: RootJsonFormat[GcsSourceConfigPayload] = jsonFormat9(GcsSourceConfigPayload.apply)
  implicit val gcsCreateSourceRequestFormat: RootJsonFormat[GcsCreateSourceRequest] = jsonFormat3(GcsCreateSourceRequest.apply)
  implicit val gcsInferRequestFormat: RootJsonFormat[GcsInferRequest] = jsonFormat2(GcsInferRequest.apply)
  implicit val s3SourceConfigPayloadFormat: RootJsonFormat[S3SourceConfigPayload] = jsonFormat11(S3SourceConfigPayload.apply)
  implicit val s3CreateSourceRequestFormat: RootJsonFormat[S3CreateSourceRequest] = jsonFormat3(S3CreateSourceRequest.apply)
  implicit val s3InferRequestFormat: RootJsonFormat[S3InferRequest] = jsonFormat2(S3InferRequest.apply)
  implicit val snowflakeSourceConfigPayloadFormat: RootJsonFormat[SnowflakeSourceConfigPayload] = jsonFormat12(SnowflakeSourceConfigPayload.apply)
  implicit val snowflakeCreateSourceRequestFormat: RootJsonFormat[SnowflakeCreateSourceRequest] = jsonFormat3(SnowflakeCreateSourceRequest.apply)
  implicit val snowflakeInferRequestFormat: RootJsonFormat[SnowflakeInferRequest] = jsonFormat2(SnowflakeInferRequest.apply)
  implicit val webhookSourceConfigPayloadFormat: RootJsonFormat[WebhookSourceConfigPayload] = jsonFormat5(WebhookSourceConfigPayload.apply)
  implicit val webhookCreateSourceRequestFormat: RootJsonFormat[WebhookCreateSourceRequest] = jsonFormat3(WebhookCreateSourceRequest.apply)
  implicit val webhookTokenCreatedResponseFormat: RootJsonFormat[WebhookTokenCreatedResponse] = jsonFormat2(WebhookTokenCreatedResponse.apply)
  implicit val webhookLastDeliveryResponseFormat: RootJsonFormat[WebhookLastDeliveryResponse] = jsonFormat2(WebhookLastDeliveryResponse.apply)
  implicit val webhookLastResultResponseFormat: RootJsonFormat[WebhookLastResultResponse] = jsonFormat3(WebhookLastResultResponse.apply)
  implicit val webhookStoredRowsResponseFormat: RootJsonFormat[WebhookStoredRowsResponse] = jsonFormat4(WebhookStoredRowsResponse.apply)
  implicit val webhookDedupeResponseFormat: RootJsonFormat[WebhookDedupeResponse]           = jsonFormat8(WebhookDedupeResponse.apply)
  implicit val webhookTokenStatusResponseFormat: RootJsonFormat[WebhookTokenStatusResponse] = jsonFormat8(WebhookTokenStatusResponse.apply)
  implicit val webhookSigningSecretResponseFormat: RootJsonFormat[WebhookSigningSecretResponse] = jsonFormat2(WebhookSigningSecretResponse.apply)
  implicit val webhookDeliveryResponseFormat: RootJsonFormat[WebhookDeliveryResponse] = jsonFormat2(WebhookDeliveryResponse.apply)
  implicit val twitchSourceConfigPayloadFormat: RootJsonFormat[TwitchSourceConfigPayload] = jsonFormat3(TwitchSourceConfigPayload.apply)
  implicit val twitchCreateSourceRequestFormat: RootJsonFormat[TwitchCreateSourceRequest] = jsonFormat3(TwitchCreateSourceRequest.apply)
  implicit val restApiAuthPayloadFormat: RootJsonFormat[RestApiAuthPayload]           = jsonFormat5(RestApiAuthPayload.apply)
  implicit val restApiConfigPayloadFormat: RootJsonFormat[RestApiConfigPayload]       = jsonFormat16(RestApiConfigPayload.apply)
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
  private val bigQuerySourceResponseFormat: RootJsonFormat[BigQuerySourceResponse] = jsonFormat7(BigQuerySourceResponse.apply)
  private val gcsSourceResponseFormat: RootJsonFormat[GcsSourceResponse] = jsonFormat7(GcsSourceResponse.apply)
  private val s3SourceResponseFormat: RootJsonFormat[S3SourceResponse] = jsonFormat7(S3SourceResponse.apply)
  private val snowflakeSourceResponseFormat: RootJsonFormat[SnowflakeSourceResponse] = jsonFormat7(SnowflakeSourceResponse.apply)
  private val webhookSourceResponseFormat: RootJsonFormat[WebhookSourceResponse] = jsonFormat7(WebhookSourceResponse.apply)
  private val twitchSourceResponseFormat: RootJsonFormat[TwitchSourceResponse] = jsonFormat7(TwitchSourceResponse.apply)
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
        case b: BigQuerySourceResponse => bigQuerySourceResponseFormat.write(b).asJsObject
        case g: GcsSourceResponse    => gcsSourceResponseFormat.write(g).asJsObject
        case s3: S3SourceResponse    => s3SourceResponseFormat.write(s3).asJsObject
        case w: WebhookSourceResponse => webhookSourceResponseFormat.write(w).asJsObject
        case tw: TwitchSourceResponse => twitchSourceResponseFormat.write(tw).asJsObject
        case f: SnowflakeSourceResponse => snowflakeSourceResponseFormat.write(f).asJsObject
        case s: StaticSourceResponse => staticSourceResponseFormat.write(s).asJsObject
        case t: TextSourceResponse   => textSourceResponseFormat.write(t).asJsObject
        case p: PdfSourceResponse    => pdfSourceResponseFormat.write(p).asJsObject
        case i: ImageSourceResponse  => imageSourceResponseFormat.write(i).asJsObject
      }
      // HEL-2288: written only when true, so every other kind's payload is unchanged.
      val billed = if (ConnectorRegistry.billedPerRead(d.`type`)) Map("billedPerRead" -> JsTrue) else Map.empty[String, JsValue]
      JsObject(inner.fields ++ billed + ("type" -> JsString(d.`type`)))
    }

    override def read(json: JsValue): DataSourceResponse = json.asJsObject.fields.get("type") match {
      case Some(JsString(DataSourceKind.Csv))     => csvSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.RestApi)) => restSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Sql))     => sqlSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.BigQuery)) => bigQuerySourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Gcs))      => gcsSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.S3))       => s3SourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Webhook))  => webhookSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Twitch))   => twitchSourceResponseFormat.read(json)
      case Some(JsString(DataSourceKind.Snowflake)) => snowflakeSourceResponseFormat.read(json)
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
  private implicit val newestObjectResponseFormat: RootJsonFormat[NewestObjectResponse] = jsonFormat2(NewestObjectResponse.apply)
  implicit val previewSourceResponseFormat: RootJsonFormat[PreviewSourceResponse]     = jsonFormat3(PreviewSourceResponse.apply)
  implicit val sqlSyncStateResponseFormat: RootJsonFormat[SqlSyncStateResponse]       = jsonFormat9(SqlSyncStateResponse.apply)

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
