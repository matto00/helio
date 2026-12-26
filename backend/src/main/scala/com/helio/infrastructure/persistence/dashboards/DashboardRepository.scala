package com.helio.infrastructure.persistence.dashboards

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.panels.{PanelGroupDbio, PanelRepository, PanelRowLocks, PanelRowMapper}
import com.helio.infrastructure.persistence.sources.ImageUploadRepository
import com.helio.api.protocols.dashboards.DashboardProtocol
import com.helio.api.protocols.panels.PanelProtocol
import com.helio.domain.model._
import com.helio.domain.panels._
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class DashboardRepository(
    protected val ctx: DbContext,
    protected val guard: DashboardWriteGuard = DashboardWriteGuard.Enforced
)(implicit protected val ec: ExecutionContext)
    extends DashboardProtocol with PanelProtocol with DashboardSnapshotOps with DashboardContentsOps with DashboardFieldWriteOps {

  import DashboardRepository._

  protected val table = TableQuery[DashboardTable]

  /** HEL-2083: the upload lookup behind `DashboardCanvasUploadGuard`, on this repository's own context. */
  lazy val imageUploads: ImageUploadRepository = new ImageUploadRepository(ctx)

  protected val permTable = TableQuery[ResourcePermissionRepository.ResourcePermissionTable]

  protected def panelRowToDomain(row: PanelRepository.PanelRow): Panel =
    PanelRowMapper.rowToDomain(row)

  protected def rowToDomain(row: DashboardRow): Dashboard =
    Dashboard(
      id         = DashboardId(row.id),
      name       = row.name,
      meta       = ResourceMeta(row.createdBy, row.createdAt, row.lastUpdated),
      appearance = row.appearance,
      layout     = row.layout,
      ownerId    = UserId(row.ownerId.toString),
      tag        = row.tag,
      layoutVersion = row.layoutVersion
    )

  protected def domainToRow(d: Dashboard): DashboardRow =
    DashboardRow(
      id          = d.id.value,
      name        = d.name,
      createdBy   = d.meta.createdBy,
      createdAt   = d.meta.createdAt,
      lastUpdated = d.meta.lastUpdated,
      appearance  = d.appearance,
      layout      = d.layout,
      ownerId     = UUID.fromString(d.ownerId.value),
      tag         = d.tag,
      // Only ever used to INSERT a new row, which always starts at 0; the trigger owns the column after that.
      layoutVersion = 0L
    )

  def findAll(ownerId: UserId, page: Page): Future[PagedResult[Dashboard]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    val baseQuery = table.filter(_.ownerId === ownerUuid)
    val countAction = baseQuery.length.result
    val sliceAction = baseQuery.sortBy(_.lastUpdated.desc).drop(page.offset).take(page.limit).result
    ctx.withUserContext(ownerId.value)(
      for {
        total <- countAction
        rows  <- sliceAction
      } yield PagedResult(rows.map(rowToDomain).toVector, total, page.offset, page.limit)
    )
  }

  /** Sharing-aware read. Returns Some if:
   *  - `callerOpt` is Some and the caller is the owner,
   *  - `callerOpt` is Some and the caller has an editor/viewer grant, or
   *  - `callerOpt` is None and a public-viewer grant exists (anonymous path).
   *  Returns None for all other cases (no existence leak). */
  def findById(id: DashboardId, callerOpt: Option[AuthenticatedUser]): Future[Option[Dashboard]] =
    ctx.withSystemContext(table.filter(_.id === id.value).result.headOption).flatMap {
      case None => Future.successful(None)
      case Some(row) =>
        val ownerId = row.ownerId.toString
        callerOpt match {
          case Some(caller) if caller.id.value == ownerId =>
            Future.successful(Some(rowToDomain(row)))

          case Some(caller) =>
            ctx.withUserContext(caller.id.value)(
              permTable
                .filter(p =>
                  p.resourceType === "dashboard" &&
                  p.resourceId   === id.value    &&
                  p.granteeId    === UUID.fromString(caller.id.value)
                )
                .exists
                .result
            ).map(hasGrant => if (hasGrant) Some(rowToDomain(row)) else None)

          case None =>
            // Public-viewer fallback: anonymous request — return only if public grant exists.
            ctx.withSystemContext(
              permTable
                .filter(p =>
                  p.resourceType === "dashboard" &&
                  p.resourceId   === id.value    &&
                  p.granteeId.isEmpty            &&
                  p.role         === "viewer"
                )
                .exists
                .result
            ).map(hasPublic => if (hasPublic) Some(rowToDomain(row)) else None)
        }
    }

  /** Owner-only read. Used for delete / duplicate where only the owner is
   *  authorised regardless of any sharing grants (design.md Q1 table). */
  def findByIdOwned(id: DashboardId, user: AuthenticatedUser): Future[Option[Dashboard]] =
    ctx.withUserContext(user.id.value)(
      table
        .filter(d => d.id === id.value && d.ownerId === UUID.fromString(user.id.value))
        .result
        .headOption
    ).map(_.map(rowToDomain))

  /** No-ACL read for the ResourceTypeRegistry owner-resolver and other
   *  privileged internal callers only. Do not use from routes or services.
   *  Documented callers: the ResourceTypeRegistry resolver, and `PublicPanelListResolver` (HEL-1587), which reads only the
   *  stored `layout` after the sharing gate has admitted the caller for that exact dashboard id. */
  def findByIdInternal(id: DashboardId): Future[Option[Dashboard]] =
    ctx.withSystemContext(table.filter(_.id === id.value).result.headOption)
      .map(_.map(rowToDomain))

  /** Owner-scoped, case-insensitive/trimmed name lookup for the get-or-create
   *  path (HEL-363 D3) — app-level check-then-insert, no DB uniqueness
   *  constraint (a hard constraint was explicitly rejected at the design gate:
   *  it would regress `duplicate`'s "(copy)" naming and `updateName`'s
   *  unchecked rename, both of which allow same-owner name collisions by
   *  design — see design.md D3). The comparison normalizes via Postgres
   *  `lower(trim(name))`, matching `RequestValidation.normalizeDashboardName`'s
   *  trim convention regardless of what the caller already normalized. */
  def findByNameOwned(name: String, ownerId: UserId): Future[Option[Dashboard]] = {
    val normalized = name.trim.toLowerCase
    val ownerUuid  = UUID.fromString(ownerId.value)
    ctx.withUserContext(ownerId.value)(
      table
        .filter(d => d.ownerId === ownerUuid && d.name.trim.toLowerCase === normalized)
        .result
        .headOption
    ).map(_.map(rowToDomain))
  }

  /** The caller's dashboard list with sharing (HEL-1773): every dashboard they own plus every dashboard on which they
   *  hold a NAMED grant (`grantee_id` = the caller; a public grant has no grantee and never matches), each with the
   *  caller's role (`owner`, `editor` or `viewer`). Paged and counted over the same query, ordered `last_updated`
   *  desc then id for stable paging.
   *
   *  One left join on the caller's own grant row, not a union, so a dashboard is listed exactly once even when its
   *  owner also holds a grant row on it (the role is `owner` whenever `owner_id` is the caller). Runs in the
   *  caller's user context, so `dashboards_select` (`helio_can_access_dashboard`) applies on the app pool too. */
  def findAllVisiblePaged(userId: UserId, page: Page): Future[PagedResult[(Dashboard, String)]] = {
    val uid = UUID.fromString(userId.value)
    val visible = table
      .joinLeft(permTable.filter(p => p.resourceType === "dashboard" && p.granteeId === uid && p.role.inSet(GrantRoles)))
      .on((d, p) => d.id === p.resourceId)
      .filter { case (d, p) => d.ownerId === uid || p.map(_.role).isDefined }
    ctx.withUserContext(userId.value)(
      for {
        total <- visible.length.result
        rows  <- visible.sortBy { case (d, _) => (d.lastUpdated.desc, d.id.asc) }.drop(page.offset).take(page.limit).result
      } yield PagedResult(
        rows.map { case (row, grant) =>
          (rowToDomain(row), if (row.ownerId == uid) AccessRoleOwner else grant.map(_.role).getOrElse(AccessRoleViewer))
        }.toVector,
        total, page.offset, page.limit
      )
    )
  }

  /** One dashboard the caller can see through ownership or a NAMED grant, with the caller's role (HEL-1785): the same
   *  join as `findAllVisiblePaged`, filtered by id, in the caller's user context so `dashboards_select` applies on the
   *  app pool. `None` for no access, for a public-only grant and for an unknown id (indistinguishable). */
  def findVisibleWithRole(id: DashboardId, userId: UserId): Future[Option[(Dashboard, String)]] = {
    val uid = UUID.fromString(userId.value)
    val visible = table
      .filter(_.id === id.value)
      .joinLeft(permTable.filter(p => p.resourceType === "dashboard" && p.granteeId === uid && p.role.inSet(GrantRoles)))
      .on((d, p) => d.id === p.resourceId)
      .filter { case (d, p) => d.ownerId === uid || p.map(_.role).isDefined }
    ctx.withUserContext(userId.value)(visible.result.headOption).map(_.map { case (row, grant) =>
      (rowToDomain(row), if (row.ownerId == uid) AccessRoleOwner else grant.map(_.role).getOrElse(AccessRoleViewer))
    })
  }

  def insert(dashboard: Dashboard): Future[Dashboard] =
    ctx.withUserContext(dashboard.ownerId.value)(table += domainToRow(dashboard))
      .map(_ => dashboard)

  /** Every panel id of the dashboard, unpaged (HEL-1233). The system context is load-bearing:
   *  the repair's "no live panel dropped" check needs the full set, and the app pool's RLS would
   *  hide panels the caller does not own. Call only after the caller's ownership of `dashboardId`
   *  has been confirmed. */
  def panelIdsInternal(dashboardId: DashboardId): Future[Set[PanelId]] =
    ctx.withSystemContext(
      TableQuery[PanelRepository.PanelTable].filter(_.dashboardId === dashboardId.value).map(_.id).result
    ).map(_.map(PanelId(_)).toSet)

  /** The panels that take a grid item (HEL-2028 D4): [[panelIdsInternal]] minus every panel a group lists as a member.
   *  Members are placed by their group, so layout repair, the layout write policy and auto-layout must not treat a
   *  member without an item as missing (re-adding it would pull it back onto the grid) nor accept an item for one. A
   *  member id that no longer exists is simply absent from both sets. */
  def gridPanelIdsInternal(dashboardId: DashboardId): Future[Set[PanelId]] = {
    val panels = TableQuery[PanelRepository.PanelTable]
    ctx.withSystemContext(
      panels.filter(_.dashboardId === dashboardId.value).map(r => (r.id, r.kind, r.groupConfig)).result
    ).map { rows =>
      val members = rows.collect { case (_, "group", cfg) => PanelGroupDbio.memberIdsOf(cfg) }.flatten.toSet
      rows.map(_._1).filterNot(members.contains).map(PanelId(_)).toSet
    }
  }

  /** Layout-only compare-and-set (HEL-1233): writes `next` only while the stored layout still
   *  equals `expected`, and touches neither name, appearance nor `last_updated` (a repair is not
   *  an edit, and must not clobber a concurrent rename). Runs under the owner's user context so
   *  the V36 `dashboards_update` policy applies. `false` = nothing matched (layout moved). */
  def updateLayoutIfUnchanged(
      id: DashboardId,
      ownerId: UserId,
      expected: DashboardLayout,
      next: DashboardLayout
  ): Future[Boolean] =
    ctx.withUserContext(ownerId.value)(
      table
        .filter(d => d.id === id.value && d.layout === expected)
        .map(_.layout)
        .update(next)
    ).map(_ > 0)

  /** Privileged delete: uses withSystemContext because DashboardService has
   *  confirmed ownership via findByIdOwned before calling this. The V36 RLS
   *  DELETE policy (owner only) would enforce the same rule on the app pool,
   *  but withSystemContext avoids the extra policy predicate evaluation. */
  def delete(id: DashboardId): Future[Boolean] =
    // HEL-1485 / HEL-1498: the panel rows go first, in id order (`PanelRowLocks`), then the dashboard cascade.
    ctx.withSystemContext(PanelRowLocks.lockForDeletion(dashboards = Seq(id.value)) andThen table.filter(_.id === id.value).delete).map(_ > 0)
}

object DashboardRepository {

  /** The roles `findAllVisiblePaged` reports (HEL-1773): the caller's own, or the named grant's. */
  val AccessRoleOwner: String  = "owner"
  val AccessRoleViewer: String = "viewer"
  private val GrantRoles: Set[String] = Set("editor", "viewer")

  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  // Bring DashboardAppearance / DashboardLayout Spray JSON formatters into scope.
  private val proto = new DashboardProtocol {}
  import proto._

  implicit val dashboardAppearanceColumnType: BaseColumnType[DashboardAppearance] =
    MappedColumnType.base[DashboardAppearance, String](
      _.toJson.compactPrint,
      StoredJson.parse(_).convertTo[DashboardAppearance]
    )

  implicit val dashboardLayoutColumnType: BaseColumnType[DashboardLayout] =
    MappedColumnType.base[DashboardLayout, String](
      _.toJson.compactPrint,
      StoredJson.parse(_).convertTo[DashboardLayout]
    )

  case class DashboardRow(
      id: String,
      name: String,
      createdBy: String,
      createdAt: Instant,
      lastUpdated: Instant,
      appearance: DashboardAppearance,
      layout: DashboardLayout,
      ownerId: UUID,
      // HEL-907 evaluator-1 CR3 (V95): extends HEL-366's resource tagging to
      // dashboards. Appended last so every pre-existing positional
      // `DashboardRow(...)` construction keeps compiling unchanged.
      tag: Option[String] = None,
      // HEL-1457 (V127): maintained by a trigger; `insert` always writes 0 (see `DashboardRepository.insert`).
      layoutVersion: Long = 0L
  )

  class DashboardTable(slickTag: Tag) extends Table[DashboardRow](slickTag, "dashboards") {
    def id          = column[String]("id", O.PrimaryKey)
    def name        = column[String]("name")
    def createdBy   = column[String]("created_by")
    def createdAt   = column[Instant]("created_at")
    def lastUpdated = column[Instant]("last_updated")
    def appearance  = column[DashboardAppearance]("appearance")
    def layout      = column[DashboardLayout]("layout")
    def ownerId     = column[UUID]("owner_id")
    // HEL-907 evaluator-1 CR3 (V95).
    def tag         = column[Option[String]]("tag")
    def layoutVersion = column[Long]("layout_version")

    def * = (id, name, createdBy, createdAt, lastUpdated, appearance, layout, ownerId, tag, layoutVersion).mapTo[DashboardRow]
  }
}
