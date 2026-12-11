package com.helio.domain.model

import java.time.Instant
import spray.json._

// HEL-1983: resource metadata and the dashboard, appearance and layout types,
// moved verbatim from `model.scala` (same package: no import-site change).

final case class ResourceMeta(createdBy: String, createdAt: Instant, lastUpdated: Instant)
/** HEL-2029: `canvas` is appended and defaulted so every positional construction compiles; when present it is painted
 *  instead of the two flat colours. */
final case class DashboardAppearance(background: String, gridBackground: String, canvas: Option[DashboardCanvas] = None)

final case class DashboardLayoutItem(panelId: PanelId, x: Int, y: Int, w: Int, h: Int)
final case class DashboardLayout(
    lg: Vector[DashboardLayoutItem],
    md: Vector[DashboardLayoutItem],
    sm: Vector[DashboardLayoutItem],
    xs: Vector[DashboardLayoutItem]
)

object DashboardAppearance {
  val Default: DashboardAppearance = DashboardAppearance(
    background = "transparent",
    gridBackground = "transparent"
  )
}

object DashboardLayout {
  val Default: DashboardLayout = DashboardLayout(
    lg = Vector.empty,
    md = Vector.empty,
    sm = Vector.empty,
    xs = Vector.empty
  )
}

final case class Dashboard(
    id: DashboardId,
    name: String,
    meta: ResourceMeta,
    appearance: DashboardAppearance,
    layout: DashboardLayout,
    ownerId: UserId,
    // HEL-907 evaluator-1 CR3: extends HEL-366's resource-tagging system
    // (data_sources/pipelines/data_types, V73) to dashboards -- appended
    // last, defaulted to None, so every pre-existing positional
    // `Dashboard(...)` construction (tests, DashboardRepository) keeps
    // compiling unchanged.
    tag: Option[String] = None,
    // HEL-1457 (V127): database-maintained, bumped whenever the stored layout changes. Appended last and
    // defaulted so every positional `Dashboard(...)` construction keeps compiling; never written by the app.
    layoutVersion: Long = 0L
)
// `PanelQuery`/`GET /api/panels/:id/query` removed outright (HEL-904 task
// 4.1) — HEL-292 panel-level aggregation and this route are retired, not
// carried over to Outputs (design.md line 195).

// `Panel` ADT lives in `Panel.scala` (trait + 7 typed subtypes under
// `panels/`). The pre-CS2c-3b flat case class is removed.

// `DataSource` lives in `DataSource.scala` (sealed trait + 4 typed subtypes).
