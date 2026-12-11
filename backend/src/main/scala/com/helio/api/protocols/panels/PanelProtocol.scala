package com.helio.api.protocols.panels

import com.helio.domain.json.CuratedDecode.{curatedDecodeError, jsonKindName}
import com.helio.api.protocols.ResourceProtocol
import com.helio.api.protocols.ResourceMetaResponse
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model._
import com.helio.domain.panels._
import spray.json._
import scala.collection.mutable
import scala.util.Try
import java.util.UUID


final case class PanelAppearancePayload(
    background: Option[String],
    color: Option[String],
    transparency: Option[Double],
    chart: Option[ChartAppearance]
)
final case class PanelAppearanceResponse(
    background: String,
    color: String,
    transparency: Double,
    chart: Option[ChartAppearance]
)

/** `{x, y, w, h}` — the grid position/size a panel was just placed at.
 *  Populated only by the create paths (`POST /api/panels`, each item of
 *  `POST /api/panels/batch`, `POST /api/panels/:id/duplicate`; HEL-909 CR1,
 *  HEL-1260); every other `PanelResponse` producer passes `None`
 *  since layout is otherwise a dashboard-owned field
 *  (`dashboards.layout`), not re-echoed per panel. */
final case class PanelLayoutResponse(x: Int, y: Int, w: Int, h: Int)

/** HEL-1071, HEL-1260: the item the server stored in EACH breakpoint when it created a panel
 *  (single create, batch create, duplicate). Authoritative: the client adopts these instead of projecting `layout`
 *  (the lg item, kept for compatibility) into md/sm/xs itself. */
final case class PanelLayoutsResponse(lg: PanelLayoutResponse, md: PanelLayoutResponse, sm: PanelLayoutResponse, xs: PanelLayoutResponse)

/** CS2c-3c discriminated wire shape: every panel response carries a `type`
 *  discriminator and a typed `config` payload whose shape is determined by
 *  the discriminator. Per-subtype flat nullable fields at the response root
 *  are gone — readers narrow on `type` and read fields from `config`.
 *
 *  `dataAsOf` (HEL-234, HEL-1177 corrected): populated ONLY by the shared public panel-list
 *  route (`PublicDashboardRoutes`, `GET /api/dashboards/:id/panels`, from the bound pipeline's
 *  `lastRunAt` for an Output panel); every other `PanelResponse.fromDomain` caller
 *  (create/update/dashboard-contents/snapshot/proposals/patchsets) passes `None`. */
final case class PanelResponse(
    id: String,
    dashboardId: String,
    title: String,
    `type`: String,
    meta: ResourceMetaResponse,
    appearance: PanelAppearanceResponse,
    // HEL-1197: `None` (key omitted on the wire) ONLY for the anonymous/share-token-only public
    // panel list (`PublicDashboardRoutes`); every other producer emits `Some(ownerId)`.
    ownerId: Option[String],
    config: JsValue,
    dataAsOf: Option[String],
    layout: Option[PanelLayoutResponse] = None,
    layouts: Option[PanelLayoutsResponse] = None,
    // HEL-1525: the dashboard's layout version right after this placement committed. Set ONLY by the
    // create/duplicate responses (`PanelRoutes.placedResponse`); every other producer leaves it `None`.
    layoutVersion: Option[Long] = None,
    // HEL-1863: `Some("removed")` ONLY on the panel-list read of an Output panel whose bound Output's creator no longer has
    // edit standing (read time only, never persisted, no domain field; every request reader ignores it). Omitted otherwise.
    outputAccess: Option[String] = None,
    // HEL-2048: `Some(kind)` ONLY on the panel-list read of a LIVE Output panel whose Output's kind is known (read time only,
    // never persisted, no domain field; every request reader ignores it). Omitted on every other panel and route.
    outputKind: Option[String] = None,
    // HEL-2028 (additive): on a SINGLE create/update response only, never on list reads or batch responses. A group write
    // that does not refuse (more than one hero) answers `warnings`; a group create or members change answers the layout
    // it stored, because the members left the grid and the client must adopt that, not project its own.
    warnings: Option[Vector[String]] = None,
    dashboardLayout: Option[DashboardLayoutEcho] = None
)

/** The dashboard layout a group write stored: `layout` is `{lg, md, sm, xs}` of `{panelId, x, y, w, h}` items. */
final case class DashboardLayoutEcho(layout: JsValue, layoutVersion: Long)

object DashboardLayoutEcho {
  def of(layout: DashboardLayout, version: Long): DashboardLayoutEcho = {
    def items(v: Vector[DashboardLayoutItem]): JsValue = JsArray(v.map { i =>
      JsObject("panelId" -> JsString(i.panelId.value), "x" -> JsNumber(i.x), "y" -> JsNumber(i.y), "w" -> JsNumber(i.w), "h" -> JsNumber(i.h))
    })
    DashboardLayoutEcho(JsObject("lg" -> items(layout.lg), "md" -> items(layout.md), "sm" -> items(layout.sm), "xs" -> items(layout.xs)), version)
  }
}
final case class PanelsResponse(items: Vector[PanelResponse])

/** Create request — `{ dashboardId, title?, type, config, appearance? }`.
 *  `config` is a typed JSON object whose shape is determined by `type`; the
 *  per-subtype decoder under `domain/panels` resolves it (tolerant of `{}`).
 *
 *  `appearance` (HEL-305) is an optional creation-time appearance with the same
 *  wire shape as the PATCH appearance (`PanelAppearancePayload`). When present
 *  it is normalized + `chartType`-validated and stored on the created panel in
 *  place of `PanelAppearance.Default`; when absent the default is applied
 *  exactly as before. Additive and non-breaking. */
final case class CreatePanelRequest(
    dashboardId: Option[String],
    title: Option[String],
    `type`: Option[String],
    config: Option[JsValue],
    appearance: Option[PanelAppearancePayload] = None
)

/** Update request — `{ title?, appearance?, type?, config? }`. `config`
 *  (when present) carries a typed patch whose shape matches the request's
 *  `type` (and at the service layer, the stored panel's type — cross-type
 *  PATCH is rejected with 400). Within `config`, fields use absent-vs-null
 *  semantics per the per-subtype `Patch.decode`.
 *
 *  `appearance` (HEL-362) is a raw `JsValue` passthrough — mirroring `config`
 *  — so the service layer can decode it against the stored panel's appearance
 *  with full absent-vs-null merge semantics via `PanelAppearance.applyPatchJson`. */
final case class UpdatePanelRequest(
    title: Option[String],
    appearance: Option[JsValue],
    `type`: Option[String],
    config: Option[JsValue]
)

/** Batch entry mirrors the single-update shape. */
final case class PanelBatchItem(
    id: String,
    title: Option[String],
    appearance: Option[JsValue],
    `type`: Option[String],
    config: Option[JsValue]
)
final case class UpdatePanelsBatchRequest(fields: Vector[String], panels: Vector[PanelBatchItem])
final case class UpdatePanelsBatchResponse(panels: Vector[PanelResponse])

/** Batch-create entry (HEL-370) — `CreatePanelRequest` minus `dashboardId`,
 *  which is lifted to the envelope (`CreatePanelsBatchRequest`) since every
 *  item in one batch targets the same dashboard (design.md D3). */
final case class CreatePanelBatchItem(
    title: Option[String],
    `type`: Option[String],
    config: Option[JsValue],
    appearance: Option[PanelAppearancePayload] = None
)
final case class CreatePanelsBatchRequest(dashboardId: Option[String], panels: Vector[CreatePanelBatchItem])
/** `layoutVersion` (HEL-1525): the one version the whole batch placement produced; `None` when nothing was created. */
final case class CreatePanelsBatchResponse(panels: Vector[PanelResponse], layoutVersion: Option[Long] = None)

/** HEL-1087 design.md D2: request body for `POST /api/panels/:id/submit` — `{"values":
 *  {"<sourceField>": <typed JSON>}}`, and NOTHING else. The write target is the panel's own
 *  persisted `dataSourceId`; a request cannot name a source, so any OTHER top-level key (e.g. a
 *  `dataSourceId` the client tried to redirect the write with) is a decode failure, not a
 *  silently-ignored extra field — mirrors `FormPanelConfig.format.read`'s closed-key strictness
 *  (schemas/panels/form-submit-request.schema.json titled `FormSubmitRequest`). */
final case class FormSubmitRequest(values: JsObject, submitKey: Option[UUID] = None)

/** HEL-1087 design.md D2/D5: one field-level validation failure on the wire — `field` names the
 *  offending key, `reason` is one of `FormSubmission.buildRow`'s pinned reasons or
 *  `DatasetRowValidator`'s `"expected <type>, got <kind>"` template
 *  (schemas/shared/field-validation-error-response.schema.json's `$defs` entry). */
final case class FieldValidationError(field: String, reason: String)

/** HEL-1087 design.md D5: the `400` body for a validation-rejected submit — `message` is kept so
 *  `extractErrorMessage` and every existing client-side error-message reader keep working
 *  unchanged; `fieldErrors` is the new, structured addition a form can actually associate per
 *  control (titled `FieldValidationErrorResponse`). */
final case class FieldValidationErrorResponse(message: String, fieldErrors: Vector[FieldValidationError])

object PanelResponse {

  /** Build a discriminated-wire response from the typed `Panel` ADT.
   *
   *  CS2c-3c collapses the prior wide-flat shape (8 nullable subtype fields
   *  at the root) to `type` + typed `config`. Per-subtype `*Config` already
   *  carries a `RootJsonFormat`; this dispatcher selects it and emits the
   *  config payload as the `config` field.
   *
   *  `dataAsOf` (HEL-234, HEL-1177 corrected): only the public panel-list route passes a value
   *  (see the class doc comment above); every other call site passes `None`.
   *
   *  `includeOwnerId` (HEL-1197, widened by HEL-1216 to ALL owner-identifying fields: `ownerId` AND
   *  `meta.createdBy`, which equals the creator's id): defaults `true` so every non-public call site
   *  is byte-identical; the public panel-list route passes `false` for any caller who is neither the
   *  dashboard's owner nor the panel's creator, so the internal owner id never reaches the public
   *  wire. One flag drives both fields so they cannot drift apart.
   *
   *  `orphanedControlIds` (HEL-1189 design.md D5): `None` (every existing call site, unchanged
   *  behavior) emits `config` via the plain `PanelConfigCodec.encodeConfig` — no `orphaned` key on
   *  any control, exactly as before this ticket. `Some(ids)` — passed only by the read path that
   *  has actually computed live orphan status against the Output's CURRENT schema/contract
   *  (`PublicDashboardRoutes`'s panel-list route, `resolveOrphanedControlIds`) — instead emits
   *  `OutputPanelConfig.responseJson`, which bakes `orphaned: Boolean` onto every control. Ignored
   *  for every non-`OutputPanel` kind. */
  def fromDomain(
      panel: Panel,
      dataAsOf: Option[String] = None,
      layout: Option[PanelLayoutResponse] = None,
      layouts: Option[PanelLayoutsResponse] = None,
      layoutVersion: Option[Long] = None,
      orphanedControlIds: Option[Set[String]] = None,
      includeOwnerId: Boolean = true,
      outputAccess: Option[String] = None,
      outputKind: Option[String] = None
  ): PanelResponse =
    PanelResponse(
      id          = panel.id.value,
      dashboardId = panel.dashboardId.value,
      title       = panel.title,
      `type`      = panel.kind,
      meta        = ResourceMetaResponse.fromDomain(panel.meta, includeCreatedBy = includeOwnerId),
      appearance  = PanelAppearanceResponse.fromDomain(panel.appearance),
      ownerId     = if (includeOwnerId) Some(panel.ownerId.value) else None,
      config      = configJsonFor(panel, orphanedControlIds),
      dataAsOf    = dataAsOf,
      layout      = layout,
      layouts     = layouts,
      layoutVersion = layoutVersion,
      outputAccess  = outputAccess,
      outputKind    = outputKind
    )

  private def configJsonFor(panel: Panel, orphanedControlIds: Option[Set[String]]): JsValue =
    (panel, orphanedControlIds) match {
      case (op: OutputPanel, Some(orphanedIds)) => OutputPanelConfig.responseJson(op.config, orphanedIds)
      case _                                    => PanelConfigCodec.encodeConfig(panel)
    }
}

object PanelAppearanceResponse {
  def fromDomain(appearance: PanelAppearance): PanelAppearanceResponse =
    PanelAppearanceResponse(
      background   = appearance.background,
      color        = appearance.color,
      transparency = appearance.transparency,
      chart        = appearance.chart
    )
}

/** `PanelProtocol extends ResourceProtocol` because `PanelResponse` carries a
 *  `ResourceMetaResponse` (and thus `panelResponseFormat`'s `jsonFormatN`
 *  macro needs `resourceMetaResponseFormat` in implicit scope at definition
 *  time). This is a passive structural dependency — `ResourceProtocol`
 *  does not depend on anything panel-related. */
trait PanelProtocol extends SprayJsonSupport with DefaultJsonProtocol with ResourceProtocol {
  // Domain helpers used by panel-scoped JSON blobs (e.g. panels referenced in layout payloads)
  implicit val panelIdFormat: JsonFormat[PanelId] = new JsonFormat[PanelId] {
    def write(id: PanelId): JsValue = JsString(id.value)
    def read(json: JsValue): PanelId = json match {
      case JsString(s) => PanelId(s)
      case x           => curatedDecodeError(s"Expected string for PanelId, got ${jsonKindName(x)}")
    }
  }
  implicit val panelTypeFormat: JsonFormat[PanelType] = new JsonFormat[PanelType] {
    def write(t: PanelType): JsValue = JsString(PanelType.asString(t))
    def read(json: JsValue): PanelType = json match {
      case JsString(s) => PanelType.fromString(s).fold(curatedDecodeError(_), identity)
      case x           => curatedDecodeError(s"Expected string for PanelType, got ${jsonKindName(x)}")
    }
  }

  implicit val chartLegendFormat: RootJsonFormat[ChartLegend]         = jsonFormat2(ChartLegend.apply)
  implicit val chartTooltipFormat: RootJsonFormat[ChartTooltip]       = jsonFormat1(ChartTooltip.apply)
  implicit val chartAxisLabelFormat: RootJsonFormat[ChartAxisLabel]   = jsonFormat2(ChartAxisLabel.apply)
  implicit val chartAxisLabelsFormat: RootJsonFormat[ChartAxisLabels] = jsonFormat2(ChartAxisLabels.apply)
  implicit val chartAppearanceFormat: RootJsonFormat[ChartAppearance] = jsonFormat5(ChartAppearance.apply)
  implicit val panelAppearanceFormat: RootJsonFormat[PanelAppearance] = jsonFormat4(PanelAppearance.apply)

  implicit val panelAppearancePayloadFormat: RootJsonFormat[PanelAppearancePayload]   = jsonFormat4(PanelAppearancePayload.apply)
  implicit val panelAppearanceResponseFormat: RootJsonFormat[PanelAppearanceResponse] = jsonFormat4(PanelAppearanceResponse.apply)
  implicit val panelLayoutResponseFormat: RootJsonFormat[PanelLayoutResponse]         = jsonFormat4(PanelLayoutResponse.apply)
  implicit val panelLayoutsResponseFormat: RootJsonFormat[PanelLayoutsResponse]       = jsonFormat4(PanelLayoutsResponse.apply)
  implicit val dashboardLayoutEchoFormat: RootJsonFormat[DashboardLayoutEcho]        = jsonFormat2(DashboardLayoutEcho.apply)
  implicit val panelResponseFormat: RootJsonFormat[PanelResponse]                     = jsonFormat16(PanelResponse.apply)
  implicit val panelsResponseFormat: RootJsonFormat[PanelsResponse]                   = jsonFormat1(PanelsResponse.apply)

  /** Create request — typed `config` raw `JsValue` field is resolved by
   *  the service via [[PanelConfigCodec.decodeCreateConfig]] once `type`
   *  is validated. The wire is `{ dashboardId?, title?, type?, config? }`. */
  implicit val createPanelRequestFormat: RootJsonFormat[CreatePanelRequest] = jsonFormat5(CreatePanelRequest.apply)

  /** Custom format for `UpdatePanelRequest` — `config` and `appearance` are
   *  both preserved as raw `JsValue` so the service can decode them against
   *  the stored panel's type/appearance with full absent-vs-null semantics. */
  implicit val updatePanelRequestFormat: RootJsonFormat[UpdatePanelRequest] =
    new RootJsonFormat[UpdatePanelRequest] {
      def write(r: UpdatePanelRequest): JsValue = {
        val fields = mutable.Map.empty[String, JsValue]
        r.title.foreach(v => fields("title") = JsString(v))
        r.appearance.foreach(v => fields("appearance") = v)
        r.`type`.foreach(v => fields("type") = JsString(v))
        r.config.foreach(v => fields("config") = v)
        JsObject(fields.toMap)
      }

      def read(json: JsValue): UpdatePanelRequest = {
        val obj = json.asJsObject
        UpdatePanelRequest(
          title      = obj.fields.get("title").map(_.convertTo[String]),
          appearance = obj.fields.get("appearance"),
          `type`     = obj.fields.get("type").map(_.convertTo[String]),
          config     = obj.fields.get("config")
        )
      }
    }

  implicit val panelBatchItemFormat: RootJsonFormat[PanelBatchItem] =
    new RootJsonFormat[PanelBatchItem] {
      def write(item: PanelBatchItem): JsValue = {
        val fields = mutable.Map.empty[String, JsValue]
        fields("id") = JsString(item.id)
        item.title.foreach(v => fields("title") = JsString(v))
        item.appearance.foreach(v => fields("appearance") = v)
        item.`type`.foreach(v => fields("type") = JsString(v))
        item.config.foreach(v => fields("config") = v)
        JsObject(fields.toMap)
      }

      def read(json: JsValue): PanelBatchItem = {
        val obj = json.asJsObject
        val id = obj.fields.get("id") match {
          case Some(JsString(s)) => s
          case _                 => curatedDecodeError("PanelBatchItem.id is required")
        }
        PanelBatchItem(
          id         = id,
          title      = obj.fields.get("title").map(_.convertTo[String]),
          appearance = obj.fields.get("appearance"),
          `type`     = obj.fields.get("type").map(_.convertTo[String]),
          config     = obj.fields.get("config")
        )
      }
    }
  implicit val updatePanelsBatchRequestFormat: RootJsonFormat[UpdatePanelsBatchRequest]   = jsonFormat2(UpdatePanelsBatchRequest.apply)
  implicit val updatePanelsBatchResponseFormat: RootJsonFormat[UpdatePanelsBatchResponse] = jsonFormat1(UpdatePanelsBatchResponse.apply)

  /** Batch-create (HEL-370) — mirrors `createPanelRequestFormat`'s plain
   *  `jsonFormatN` derivation (no absent-vs-null merge semantics needed here,
   *  unlike the PATCH batch formats above: every field is create-time only). */
  implicit val createPanelBatchItemFormat: RootJsonFormat[CreatePanelBatchItem] = jsonFormat4(CreatePanelBatchItem.apply)
  implicit val createPanelsBatchRequestFormat: RootJsonFormat[CreatePanelsBatchRequest] = jsonFormat2(CreatePanelsBatchRequest.apply)
  implicit val createPanelsBatchResponseFormat: RootJsonFormat[CreatePanelsBatchResponse] = jsonFormat2(CreatePanelsBatchResponse.apply)

  /** HEL-1087 design.md D2: hand-rolled, strict — `values` and (HEL-1175) the optional `submitKey` are the ONLY
   *  recognized keys; any other top-level key (e.g. a `dataSourceId` attempting to redirect the write) is a decode
   *  failure, mirroring `FormPanelConfig.format.read`'s closed-key strictness (tasks.md 1.6). `submitKey` must be a
   *  JSON string in canonical UUID form (`UUID.fromString` alone also accepts short forms such as `1-1-1-1-1`). */
  implicit val formSubmitRequestFormat: RootJsonFormat[FormSubmitRequest] = new RootJsonFormat[FormSubmitRequest] {
    def write(r: FormSubmitRequest): JsValue =
      JsObject(Map("values" -> r.values) ++ r.submitKey.map(k => "submitKey" -> (JsString(k.toString): JsValue)))

    private def readKey(json: JsValue): UUID = json match {
      case JsString(raw) =>
        Try(UUID.fromString(raw)).toOption.filter(_.toString == raw.toLowerCase)
          .getOrElse(curatedDecodeError("submitKey must be a UUID"))
      case x => curatedDecodeError(s"submitKey must be a UUID string, got ${jsonKindName(x)}")
    }

    def read(json: JsValue): FormSubmitRequest = json match {
      case JsObject(fields) =>
        val unknown = fields.keySet - "values" - "submitKey"
        if (unknown.nonEmpty)
          curatedDecodeError(s"Unrecognized submit attribute(s) (${unknown.size})")
        val key = fields.get("submitKey").map(readKey)
        fields.get("values") match {
          case Some(v: JsObject) => FormSubmitRequest(v, key)
          case Some(x)           => curatedDecodeError(s"values must be an object, got ${jsonKindName(x)}")
          case None              => curatedDecodeError("values is required")
        }
      case x => curatedDecodeError(s"submit request must be an object, got ${jsonKindName(x)}")
    }
  }

  implicit val fieldValidationErrorFormat: RootJsonFormat[FieldValidationError] = jsonFormat2(FieldValidationError.apply)
  implicit val fieldValidationErrorResponseFormat: RootJsonFormat[FieldValidationErrorResponse] =
    jsonFormat2(FieldValidationErrorResponse.apply)
}
