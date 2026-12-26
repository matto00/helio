package com.helio.infrastructure.persistence.panels

import com.helio.domain.model.{DashboardId, DashboardLayout, PanelId, StoredJson}
import com.helio.domain.panels.{GroupPanel, GroupPanelConfig}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.services.panels.{GroupLayout, PlacementSizes}
import slick.jdbc.PostgresProfile.api._
import spray.json._
// After the wildcard on purpose, as in `PanelLayoutPlacement`: the layout column's mapping is this one.
import DashboardRepository.{dashboardLayoutColumnType, instantColumnType}

import java.time.Instant
import scala.concurrent.ExecutionContext
import scala.util.Try

/** A group write refused by its membership checks; rolls the transaction back. The service maps it to `400`. */
final case class GroupMembershipRejected(message: String) extends RuntimeException(message)

/** The stored layout a group write produced, and the version the V127 trigger assigned to it. */
final case class GroupLayoutResult(layout: DashboardLayout, layoutVersion: Long)

/** The transactional half of every group write (HEL-2028 design D2), run INSIDE the caller's transaction.
 *
 *  Lock sequence (`panel-row-lock-order`): (1) one id-ordered `FOR UPDATE` over the group row and every panel in its
 *  old and new member lists; (2) the dashboard row `FOR UPDATE`; (3) the group's config and the membership are
 *  re-read as fresh statements (READ COMMITTED sees a committed winner), locking any member the first read missed;
 *  (4) the config and layout writes. Two concurrent creates listing the same panel both lock that row, so the second
 *  reads it as taken and is refused. */
private[persistence] object PanelGroupDbio {

  private val panels     = TableQuery[PanelRepository.PanelTable]
  private val dashboards = TableQuery[DashboardRepository.DashboardTable]

  private def reject[A](message: String): DBIO[A] = DBIO.failed(GroupMembershipRejected(message))

  /** Step 1/3: lock the named rows of this dashboard in id order; returns the ids actually locked.
    * The lock orders this write against a concurrent member delete or patch (which then sees the committed
    * membership, or this write sees the row gone) and always precedes the dashboard-row lock, so two writers
    * cannot take the two locks in opposite orders. */
  private def lockRows(dashboardId: String, ids: Set[String])(implicit ec: ExecutionContext): DBIO[Set[String]] =
    if (ids.isEmpty) DBIO.successful(Set.empty)
    else
      panels.filter(r => r.dashboardId === dashboardId && r.id.inSet(ids)).sortBy(_.id).map(_.id).forUpdate.result.map(_.toSet)

  /** Step 2: lock the dashboard row and read its layout. */
  private def lockedLayout(dashboardId: String)(implicit ec: ExecutionContext): DBIO[DashboardLayout] =
    dashboards.filter(_.id === dashboardId).map(_.layout).forUpdate.result.headOption.flatMap {
      case None         => DBIO.failed(new PlacementTargetMissing(DashboardId(dashboardId)))
      case Some(layout) => DBIO.successful(layout)
    }

  private def storeLayout(dashboardId: String, next: DashboardLayout)(implicit ec: ExecutionContext): DBIO[GroupLayoutResult] =
    dashboards.filter(_.id === dashboardId).map(r => (r.layout, r.lastUpdated)).update((next, Instant.now())).andThen(
      dashboards.filter(_.id === dashboardId).map(_.layoutVersion).result.head
    ).map(GroupLayoutResult(next, _))

  /** The member ids of a stored `group_config`; an undecodable value reads as no members (the tolerant read path). */
  def memberIdsOf(config: Option[String]): Vector[String] =
    config.fold(Vector.empty[String])(c => Try(GroupPanelConfig.decode(StoredJson.parse(c)).members.map(_.panelId)).getOrElse(Vector.empty))

  /** Step 3: every member is a live panel of this dashboard that is not a group and is in no other group. A dangling id
   *  that is submitted fails as not found; dangling ids stored in another group's config never block (they match no
   *  live panel). */
  private def validateMembers(dashboardId: String, groupId: Option[String], members: Vector[String])(implicit ec: ExecutionContext): DBIO[Unit] =
    for {
      rows   <- panels.filter(_.id.inSet(members.toSet)).map(r => (r.id, r.dashboardId, r.kind)).result
      groups <- panels.filter(r => r.dashboardId === dashboardId && r.kind === GroupPanel.Kind).map(r => (r.id, r.groupConfig)).result
      _ <- {
        val byId = rows.map(r => r._1 -> r).toMap
        val bad  = members.flatMap(id => byId.get(id) match {
          case Some((_, d, k)) if d == dashboardId => if (k == GroupPanel.Kind) Some(GroupPanel.NestedMessage) else None
          case _                                   => Some(GroupPanel.NotFoundMessage)
        }).headOption
        val taken = groups.filterNot(g => groupId.contains(g._1)).flatMap(g => memberIdsOf(g._2)).toSet
        bad match {
          case Some(msg)                                => reject[Unit](msg)
          case None if members.exists(taken.contains)   => reject[Unit](GroupPanel.AlreadyGroupedMessage)
          case None                                     => DBIO.successful(())
        }
      }
    } yield ()

  /** Group create: `insert` (the group row) runs after the dashboard lock and the membership check. */
  def createGroup(
      dashboardId: DashboardId,
      groupId: PanelId,
      members: Vector[String],
      sizes: PlacementSizes,
      insert: DBIO[Any]
  )(implicit ec: ExecutionContext): DBIO[GroupLayoutResult] =
    for {
      _      <- lockRows(dashboardId.value, members.toSet)
      layout <- lockedLayout(dashboardId.value)
      _      <- validateMembers(dashboardId.value, None, members)
      _      <- insert
      stored <- storeLayout(dashboardId.value, GroupLayout.createGroup(layout, groupId, members.map(PanelId(_)).toSet, sizes))
    } yield stored

  /** The stored members of group `groupId`, locking any not already locked by `held`. */
  private def reReadAndLockMore(dashboardId: String, groupId: String, held: Set[String])(implicit ec: ExecutionContext): DBIO[Vector[String]] =
    panels.filter(_.id === groupId).map(_.groupConfig).result.headOption.flatMap { cfg =>
      val now = memberIdsOf(cfg.flatten)
      lockRows(dashboardId, now.toSet -- held).map(_ => now)
    }

  /** The ids of `ids` that are still panels of this dashboard, in the order of `ids`. */
  private def live(dashboardId: String, ids: Vector[String])(implicit ec: ExecutionContext): DBIO[Vector[String]] =
    if (ids.isEmpty) DBIO.successful(Vector.empty)
    else panels.filter(r => r.dashboardId === dashboardId && r.id.inSet(ids.toSet)).map(_.id).result.map { found =>
      val set = found.toSet
      ids.filter(set.contains)
    }

  /** A members change of an existing group. `preOld` is the unlocked pre-read of the stored list (step 1's set). */
  def changeMembers(
      dashboardId: DashboardId,
      groupId: String,
      preOld: Vector[String],
      newMembers: Vector[String]
  )(implicit ec: ExecutionContext): DBIO[GroupLayoutResult] = {
    val held = preOld.toSet ++ newMembers + groupId
    for {
      _      <- lockRows(dashboardId.value, held)
      layout <- lockedLayout(dashboardId.value)
      oldNow <- reReadAndLockMore(dashboardId.value, groupId, held)
      _      <- if (newMembers.contains(groupId)) reject[Unit]("A group cannot contain itself") else DBIO.successful(())
      _      <- validateMembers(dashboardId.value, Some(groupId), newMembers)
      gone   <- live(dashboardId.value, oldNow.filterNot(newMembers.toSet))
      stored <- storeLayout(
        dashboardId.value,
        GroupLayout.changeMembers(layout, newMembers.filterNot(oldNow.toSet).map(PanelId(_)).toSet, gone.map(PanelId(_)))
      )
    } yield stored
  }

  /** Group delete: its live members return to the grid, then `delete` (the row delete) runs. */
  def deleteGroup(
      dashboardId: DashboardId,
      groupId: String,
      preOld: Vector[String],
      delete: DBIO[Any]
  )(implicit ec: ExecutionContext): DBIO[GroupLayoutResult] = {
    val held = preOld.toSet + groupId
    for {
      _      <- lockRows(dashboardId.value, held)
      layout <- lockedLayout(dashboardId.value)
      oldNow <- reReadAndLockMore(dashboardId.value, groupId, held)
      alive  <- live(dashboardId.value, oldNow)
      stored <- storeLayout(dashboardId.value, GroupLayout.deleteGroup(layout, PanelId(groupId), alive.map(PanelId(_))))
      _      <- delete
    } yield stored
  }
}
