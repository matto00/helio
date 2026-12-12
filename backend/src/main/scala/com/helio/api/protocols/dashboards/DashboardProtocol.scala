package com.helio.api.protocols.dashboards

import com.helio.api.protocols.ResourceMetaResponse
import com.helio.api.protocols.panels.{PanelAppearancePayload, PanelProtocol, PanelResponse}
import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import com.helio.domain.model._
import com.helio.domain.panels._
import spray.json._


/** HEL-2029: `canvas` is carried raw (`Option[JsValue]`, `null` reads as absent) so `DashboardServiceValidation` can decode it
 *  with a field-naming `Either` instead of the entity unmarshaller failing first with a generic message. */
final case class DashboardAppearancePayload(
    background: Option[String],
    gridBackground: Option[String],
    canvas: Option[JsValue] = None
)
final case class DashboardLayoutItemPayload(panelId: String, x: Int, y: Int, w: Int, h: Int)
final case class DashboardLayoutPayload(
    lg: Vector[DashboardLayoutItemPayload],
    md: Vector[DashboardLayoutItemPayload],
    sm: Vector[DashboardLayoutItemPayload],
    xs: Vector[DashboardLayoutItemPayload]
)
/** HEL-1071: a layout PATCH may carry any non-empty subset of breakpoints; an absent one is
 *  preserved as stored. (The snapshot import/export wire keeps the all-four [[DashboardLayoutPayload]].) */
final case class DashboardLayoutPatchPayload(
    lg: Option[Vector[DashboardLayoutItemPayload]] = None,
    md: Option[Vector[DashboardLayoutItemPayload]] = None,
    sm: Option[Vector[DashboardLayoutItemPayload]] = None,
    xs: Option[Vector[DashboardLayoutItemPayload]] = None
)
/** `canvas` is OMITTED (never `null`) when absent, re-serialised from the parsed domain type (HEL-2029). */
final case class DashboardAppearanceResponse(background: String, gridBackground: String, canvas: Option[JsValue] = None)
/** HEL-2029 D6: exactly the three background fields of a dashboard, built field by field for the share view. */
final case class PublicDashboardBackground(color: String, gridColor: String, canvas: Option[JsValue] = None)
final case class DashboardLayoutItemResponse(panelId: String, x: Int, y: Int, w: Int, h: Int)
final case class DashboardLayoutResponse(
    lg: Vector[DashboardLayoutItemResponse],
    md: Vector[DashboardLayoutItemResponse],
    sm: Vector[DashboardLayoutItemResponse],
    xs: Vector[DashboardLayoutItemResponse]
)
/** HEL-1587: `GET /api/dashboards/:id/panels` -- the paged panel list plus the dashboard's stored layout, each breakpoint
 *  filtered to the panels in this response. Items carry exactly `panelId, x, y, w, h`; no layout version, appearance or
 *  owner id. */
final case class PublicPanelListResponse(
    items: Vector[PanelResponse],
    total: Int,
    offset: Int,
    limit: Int,
    layout: DashboardLayoutResponse,
    dashboardBackground: PublicDashboardBackground
)

final case class DashboardResponse(
    id: String,
    name: String,
    meta: ResourceMetaResponse,
    appearance: DashboardAppearanceResponse,
    layout: DashboardLayoutResponse,
    ownerId: String,
    // HEL-907 evaluator-1 CR3 (V95): free-form grouping tag, HEL-366's
    // existing convention extended to dashboards. Omitted on the wire when
    // unset (spray-json drops `Option = None`) -- same convention as
    // DataSourceResponse/PipelineSummaryResponse's own `tag`.
    tag: Option[String] = None,
    // HEL-1457 (V127): bumped by the database whenever the stored layout changes; a client echoes it back as
    // `expectedLayoutVersion` so a stale layout save is refused instead of overwriting.
    layoutVersion: Long = 0L,
    // HEL-1646: true when the dashboard has at least one output panel bound to an Output. Emitted ONLY by
    // `GET /api/dashboards` (every other response leaves it None, which spray-json omits); the phone skeleton
    // reads it to reserve the refreshed-line slot before the panels have loaded.
    hasPipelineFedPanels: Option[Boolean] = None,
    // HEL-1773: the caller's role on this dashboard (`owner` | `editor` | `viewer`). Always set by `GET /api/dashboards`;
    // the owner-only responses (create, duplicate, layout repair) set `owner`; any other response leaves it None
    // (omitted on the wire) and the client keeps the role it already knows.
    accessRole: Option[String] = None
)
/** Body of the 409 a stale layout write gets: `dashboard` is the row as it is now (HEL-1457). */
final case class LayoutConflictResponse(message: String, dashboard: DashboardResponse)
final case class DashboardsResponse(items: Vector[DashboardResponse])
final case class DuplicateDashboardResponse(dashboard: DashboardResponse, panels: Vector[PanelResponse])
// HEL-363: `ifExists` is an opt-in get-or-create flag. `Some("return")` looks
// up an owner-scoped, case-insensitive/trimmed name match and returns it
// (200) instead of creating a duplicate; any other value (or absence) leaves
// `create` byte-for-byte unchanged (always creates, 201) — see design.md D3.
final case class CreateDashboardRequest(
    name: Option[String],
    ifExists: Option[String] = None,
    tag: Option[String] = None // HEL-907 evaluator-1 CR3: appended last with a default value
)
final case class UpdateDashboardRequest(
    name: Option[String],
    appearance: Option[DashboardAppearancePayload],
    layout: Option[DashboardLayoutPatchPayload],
    // HEL-1457: only valid alongside `layout`; the write is refused with 409 unless the stored layout is still this version.
    expectedLayoutVersion: Option[Long] = None
)
final case class UpdateDashboardBatchRequest(fields: Vector[String], dashboard: UpdateDashboardRequest)


/** One `{panelId, w, h}` size to pack — sizes only, no position. `kind` is
 *  never part of the wire shape; `AutoLayoutService` resolves it server-side
 *  from the dashboard's actual panels (design.md D4). */
final case class AutoLayoutItemPayload(panelId: String, w: Int, h: Int)

/** Body of `POST /api/dashboards/:id/auto-layout` (HEL-367). HEL-1071: `breakpoint` absent packs every
 *  breakpoint at its own column count; present (`lg|md|sm|xs`) packs only that breakpoint (`w` in its
 *  units) and leaves the others untouched. `cols` is
 *  optional and defaults to 12 (matches `DesktopPanelGrid`'s `lg` breakpoint
 *  column count) — see design.md D1. HEL-1457: `expectedLayoutVersion`, if given, refuses the pack with 409
 *  unless the stored layout is still that `layoutVersion`. */
final case class AutoLayoutRequest(items: Vector[AutoLayoutItemPayload], cols: Option[Int], breakpoint: Option[String] = None, expectedLayoutVersion: Option[Long] = None)


/** Snapshot panel entry (CS2c-3c discriminated wire shape).
 *
 *  Carries the panel's `type` discriminator and a typed `config` payload
 *  whose shape is determined by `type` (mirroring [[PanelResponse]]).
 *  Per-subtype flat fields at the entry root are gone — the importer
 *  reconstructs the typed config via [[PanelConfigCodec.decodeCreateConfig]].
 *
 *  CS2c-3c also closes the pre-existing Image / Divider data-loss bug —
 *  those subtypes' config fields now survive export → import round-trips.
 *
 *  HEL-368: `id` is an additive, decode-tolerant field carrying the panel's
 *  real (non-remapped) server-assigned id, for programmatic/agent readers
 *  (e.g. the MCP `get_dashboard` tool). `snapshotId` remains the sole handle
 *  the importer uses for layout remapping — `id` is ignored on import and
 *  `Option` so pre-existing exported files (lacking this key) still decode. */
final case class DashboardSnapshotPanelEntry(
    snapshotId: String,
    id: Option[String],
    title: String,
    `type`: String,
    appearance: PanelAppearancePayload,
    config: JsValue
)
final case class DashboardSnapshotDashboardEntry(
    name: String,
    appearance: DashboardAppearancePayload,
    layout: DashboardLayoutPayload
)
final case class DashboardSnapshotPayload(
    version: Int,
    dashboard: DashboardSnapshotDashboardEntry,
    panels: Vector[DashboardSnapshotPanelEntry]
)

object DashboardResponse {
  def withRole(dashboard: Dashboard, accessRole: Option[String]): DashboardResponse =
    fromDomain(dashboard).copy(accessRole = accessRole)

  def fromDomain(dashboard: Dashboard): DashboardResponse =
    DashboardResponse(
      id         = dashboard.id.value,
      name       = dashboard.name,
      meta       = ResourceMetaResponse.fromDomain(dashboard.meta),
      appearance = DashboardAppearanceResponse.fromDomain(dashboard.appearance),
      layout     = DashboardLayoutResponse.fromDomain(dashboard.layout),
      ownerId    = dashboard.ownerId.value,
      tag        = dashboard.tag,
      layoutVersion = dashboard.layoutVersion
    )
}

object DashboardAppearanceResponse {
  def fromDomain(appearance: DashboardAppearance): DashboardAppearanceResponse =
    DashboardAppearanceResponse(
      background     = appearance.background,
      gridBackground = appearance.gridBackground,
      canvas         = appearance.canvas.map(DashboardCanvas.encode)
    )
}

object PublicDashboardBackground {
  def fromDomain(appearance: DashboardAppearance): PublicDashboardBackground =
    PublicDashboardBackground(
      color     = appearance.background,
      gridColor = appearance.gridBackground,
      canvas    = appearance.canvas.map(publicCanvas)
    )

  /** HEL-2083 D3: the share view's allow-list encoder. Each kind's fields are written by name, so a field added to a kind
   *  later never reaches an anonymous caller by default (it never delegates to `DashboardCanvas.encode`). */
  private[dashboards] def publicCanvas(canvas: DashboardCanvas): JsObject = canvas match {
    case DashboardCanvas.Gradient(stops, direction) =>
      JsObject("kind" -> JsString("gradient"), "stops" -> JsArray(stops.map(JsString(_))), "direction" -> JsString(direction))
    case DashboardCanvas.Texture(texture) =>
      JsObject("kind" -> JsString("texture"), "texture" -> JsString(texture))
    case DashboardCanvas.Image(uploadId, fit) =>
      JsObject("kind" -> JsString("image"), "uploadId" -> JsString(uploadId), "fit" -> JsString(fit))
  }
}

object DashboardLayoutItemPayload {
  def toDomain(item: DashboardLayoutItemPayload): DashboardLayoutItem =
    DashboardLayoutItem(
      panelId = PanelId(item.panelId),
      x       = item.x,
      y       = item.y,
      w       = item.w,
      h       = item.h
    )
}

object DashboardLayoutPatchPayload {
  def full(layout: DashboardLayoutPayload): DashboardLayoutPatchPayload =
    DashboardLayoutPatchPayload(Some(layout.lg), Some(layout.md), Some(layout.sm), Some(layout.xs))
}

object DashboardLayoutPayload {
  def toDomain(layout: DashboardLayoutPayload): DashboardLayout =
    DashboardLayout(
      lg = layout.lg.map(DashboardLayoutItemPayload.toDomain),
      md = layout.md.map(DashboardLayoutItemPayload.toDomain),
      sm = layout.sm.map(DashboardLayoutItemPayload.toDomain),
      xs = layout.xs.map(DashboardLayoutItemPayload.toDomain)
    )
}

object DashboardLayoutItemResponse {
  def fromDomain(item: DashboardLayoutItem): DashboardLayoutItemResponse =
    DashboardLayoutItemResponse(
      panelId = item.panelId.value,
      x       = item.x,
      y       = item.y,
      w       = item.w,
      h       = item.h
    )
}

object DashboardLayoutResponse {
  def fromDomain(layout: DashboardLayout): DashboardLayoutResponse =
    DashboardLayoutResponse(
      lg = layout.lg.map(DashboardLayoutItemResponse.fromDomain),
      md = layout.md.map(DashboardLayoutItemResponse.fromDomain),
      sm = layout.sm.map(DashboardLayoutItemResponse.fromDomain),
      xs = layout.xs.map(DashboardLayoutItemResponse.fromDomain)
    )
}

object DashboardSnapshotPanelEntry {
  /** Build a discriminated-wire snapshot entry from the typed `Panel` ADT.
   *
   *  CS2c-3c collapses the prior wide-flat shape to `type` + typed `config`,
   *  delegating the per-subtype payload to [[PanelConfigCodec.encodeConfig]].
   *  Image and Divider config fields now round-trip (closing the pre-existing
   *  data-loss bug — the prior flat shape omitted them from the snapshot). */
  def fromDomain(panel: Panel): DashboardSnapshotPanelEntry =
    DashboardSnapshotPanelEntry(
      snapshotId = panel.id.value,
      id         = Some(panel.id.value),
      title      = panel.title,
      `type`     = panel.kind,
      appearance = PanelAppearancePayload(
        background   = Some(panel.appearance.background),
        color        = Some(panel.appearance.color),
        transparency = Some(panel.appearance.transparency),
        chart        = panel.appearance.chart
      ),
      config = PanelConfigCodec.encodeConfig(panel)
    )
}

object DashboardSnapshotPayload {

  /** CS2c-3c snapshot wire version. Bumped from `1` because the panel-entry
   *  wire shape collapsed to `type` + typed `config`. Importer rejects any
   *  other version with HTTP 400 per design.md D3. */
  val CurrentVersion: Int = 2
}

/** `DashboardProtocol extends PanelProtocol` is the single inter-trait
 *  dependency in this split: `DashboardSnapshotPanelEntry` carries a
 *  `PanelAppearancePayload`, so its format needs `panelAppearancePayloadFormat`
 *  in implicit scope. Likewise `DuplicateDashboardResponse` needs
 *  `panelResponseFormat`. Mixing in `PanelProtocol` here makes those
 *  available at trait-resolution time. */
trait DashboardProtocol extends SprayJsonSupport with DefaultJsonProtocol with PanelProtocol {
  // Domain helpers used by dashboard JSON blobs
  // HEL-2029: hand-written so a stored `canvas` that no longer parses reads as absent (never fails a read) and an absent
  // canvas is omitted from the stored JSON (so pre-deploy fingerprints and journaled snapshots still match).
  implicit val dashboardAppearanceFormat: RootJsonFormat[DashboardAppearance] = new RootJsonFormat[DashboardAppearance] {
    def write(a: DashboardAppearance): JsValue =
      JsObject(
        Map[String, JsValue]("background" -> JsString(a.background), "gridBackground" -> JsString(a.gridBackground)) ++
          a.canvas.map(c => "canvas" -> DashboardCanvas.encode(c))
      )
    def read(value: JsValue): DashboardAppearance =
      value.asJsObject.getFields("background", "gridBackground") match {
        case Seq(JsString(background), JsString(gridBackground)) =>
          DashboardAppearance(
            background,
            gridBackground,
            value.asJsObject.fields.get("canvas").flatMap(DashboardCanvas.decodeLenient)
          )
        case _ => deserializationError("Expected a dashboard appearance with background and gridBackground")
      }
  }
  implicit val dashboardLayoutItemFormat: RootJsonFormat[DashboardLayoutItem] = jsonFormat5(DashboardLayoutItem.apply)
  implicit val dashboardLayoutFormat: RootJsonFormat[DashboardLayout]         = jsonFormat4(DashboardLayout.apply)

  implicit val dashboardAppearancePayloadFormat: RootJsonFormat[DashboardAppearancePayload]   = jsonFormat3(DashboardAppearancePayload.apply)
  implicit val dashboardLayoutItemPayloadFormat: RootJsonFormat[DashboardLayoutItemPayload]   = jsonFormat5(DashboardLayoutItemPayload.apply)
  implicit val dashboardLayoutPayloadFormat: RootJsonFormat[DashboardLayoutPayload]           = jsonFormat4(DashboardLayoutPayload.apply)
  implicit val dashboardLayoutPatchPayloadFormat: RootJsonFormat[DashboardLayoutPatchPayload] = jsonFormat4(DashboardLayoutPatchPayload.apply)
  implicit val dashboardAppearanceResponseFormat: RootJsonFormat[DashboardAppearanceResponse] = jsonFormat3(DashboardAppearanceResponse.apply)
  implicit val dashboardLayoutItemResponseFormat: RootJsonFormat[DashboardLayoutItemResponse] = jsonFormat5(DashboardLayoutItemResponse.apply)
  implicit val dashboardLayoutResponseFormat: RootJsonFormat[DashboardLayoutResponse]         = jsonFormat4(DashboardLayoutResponse.apply)
  implicit val publicDashboardBackgroundFormat: RootJsonFormat[PublicDashboardBackground]     = jsonFormat3(PublicDashboardBackground.apply)
  implicit val publicPanelListResponseFormat: RootJsonFormat[PublicPanelListResponse]         = jsonFormat6(PublicPanelListResponse.apply)
  implicit val dashboardResponseFormat: RootJsonFormat[DashboardResponse]                     = jsonFormat10(DashboardResponse.apply)
  implicit val layoutConflictResponseFormat: RootJsonFormat[LayoutConflictResponse]           = jsonFormat2(LayoutConflictResponse.apply)
  implicit val dashboardsResponseFormat: RootJsonFormat[DashboardsResponse]                   = jsonFormat1(DashboardsResponse.apply)
  implicit val duplicateDashboardResponseFormat: RootJsonFormat[DuplicateDashboardResponse]   = jsonFormat2(DuplicateDashboardResponse.apply)
  implicit val createDashboardRequestFormat: RootJsonFormat[CreateDashboardRequest]           = jsonFormat3(CreateDashboardRequest.apply)
  implicit val updateDashboardRequestFormat: RootJsonFormat[UpdateDashboardRequest]           = jsonFormat4(UpdateDashboardRequest.apply)
  implicit val updateDashboardBatchRequestFormat: RootJsonFormat[UpdateDashboardBatchRequest] = jsonFormat2(UpdateDashboardBatchRequest.apply)

  implicit val autoLayoutItemPayloadFormat: RootJsonFormat[AutoLayoutItemPayload] = jsonFormat3(AutoLayoutItemPayload.apply)
  implicit val autoLayoutRequestFormat: RootJsonFormat[AutoLayoutRequest]         = jsonFormat4(AutoLayoutRequest.apply)

  implicit val dashboardSnapshotPanelEntryFormat: RootJsonFormat[DashboardSnapshotPanelEntry]         = jsonFormat6(DashboardSnapshotPanelEntry.apply)
  implicit val dashboardSnapshotDashboardEntryFormat: RootJsonFormat[DashboardSnapshotDashboardEntry] = jsonFormat3(DashboardSnapshotDashboardEntry.apply)
  implicit val dashboardSnapshotPayloadFormat: RootJsonFormat[DashboardSnapshotPayload]               = jsonFormat3(DashboardSnapshotPayload.apply)
}
