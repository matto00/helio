package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model.DashboardId
import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.Future

/** HEL-1863: the standing predicate shared by every SQL that decides whether a panel's bound Output may be served.
 *
 *  An Output is LIVE on a dashboard only while its creator (`outputs.owner_id`) is the dashboard's owner or holds an
 *  `editor` grant on the dashboard, AND is the Output's pipeline owner or holds an `editor` grant on that pipeline. A
 *  `viewer` grant and the public grant (`grantee_id IS NULL`) never count: `grantee_id = <creator>` excludes the NULL grant by
 *  construction and `role = 'editor'` excludes a viewer.
 *
 *  Aliases are fixed by the caller: Output `o`, pipeline `pl`, dashboard `d`. Plain text (no bind parameters), so it is
 *  spliced with `#$`; it contains no caller input. */
object OutputStanding {
  val Predicate: String =
    """((o.owner_id = d.owner_id
      |    OR EXISTS (SELECT 1 FROM resource_permissions rp
      |               WHERE rp.resource_type = 'dashboard' AND rp.resource_id = d.id
      |                 AND rp.grantee_id = o.owner_id AND rp.role = 'editor'))
      |  AND (o.owner_id = pl.owner_id
      |    OR EXISTS (SELECT 1 FROM resource_permissions rp
      |               WHERE rp.resource_type = 'pipeline' AND rp.resource_id = pl.id
      |                 AND rp.grantee_id = o.owner_id AND rp.role = 'editor')))""".stripMargin
}

private[pipelines] trait OutputStandingOps { self: OutputRepository =>

  /** The ids among `outputIds` that are live on `dashboardId`: one statement for the whole request, explicit predicates, on
   *  the privileged pool. System context is correct and required: an anonymous share-link or public viewer has no
   *  `app.current_user_id`, and under the caller's own context RLS would hide the creator's grants (a dashboard owner cannot
   *  see another user's grant on a third user's pipeline). Safe because it reads only a verdict per id the caller's route
   *  already resolved for a dashboard the caller was admitted to, and returns no row content. */
  def liveOutputIds(dashboardId: DashboardId, outputIds: Iterable[String]): Future[Set[String]] = {
    val ids = outputIds.toVector.distinct
    if (ids.isEmpty) Future.successful(Set.empty)
    else
      ctx
        .withSystemContext(
          sql"""SELECT o.id FROM outputs o
                JOIN pipelines pl ON pl.id = o.pipeline_id
                JOIN dashboards d ON d.id = ${dashboardId.value}
                WHERE o.id = ANY($ids) AND #${OutputStanding.Predicate}""".as[String]
        )
        .map(_.toSet)
  }

  /** HEL-2048: the same statement as `liveOutputIds` (same predicate, same pool, same system context, still ONE statement for
   *  the request) with the Output's stored `kind` text selected too: Output id -> raw kind, for the ids that are live. Liveness
   *  is the map's KEYS alone; the kind is returned undecoded (the caller decodes it, and an undecodable kind must never make a
   *  live Output look removed). Safe for the reasons `liveOutputIds` is: it reads only a verdict plus a display hint per id the
   *  caller's route already resolved for a dashboard the caller was admitted to, and no row content. */
  def liveOutputKinds(dashboardId: DashboardId, outputIds: Iterable[String]): Future[Map[String, String]] = {
    val ids = outputIds.toVector.distinct
    if (ids.isEmpty) Future.successful(Map.empty)
    else
      ctx
        .withSystemContext(
          sql"""SELECT o.id, o.kind FROM outputs o
                JOIN pipelines pl ON pl.id = o.pipeline_id
                JOIN dashboards d ON d.id = ${dashboardId.value}
                WHERE o.id = ANY($ids) AND #${OutputStanding.Predicate}""".as[(String, String)]
        )
        .map(_.toMap)
  }

  /** HEL-2002: of `dashboardIds`, those with at least one output panel whose bound Output is live on that dashboard under the
   *  same predicate (`OutputStanding.Predicate`): one statement for the whole page, on the privileged pool, so the dashboard
   *  list's `hasPipelineFedPanels` agrees with the panel list's `outputAccess` (a removed panel never counts). System context
   *  for the same reason as `liveOutputIds` (the creator's grants are invisible to the caller under RLS). Safe because the
   *  ids are the page the caller's own list query already admitted, and the result is a subset of them with no row content. */
  def pipelineFedDashboardIds(dashboardIds: Vector[DashboardId]): Future[Set[DashboardId]] = {
    val ids = dashboardIds.map(_.value).distinct
    if (ids.isEmpty) Future.successful(Set.empty)
    else
      ctx
        .withSystemContext(
          sql"""SELECT DISTINCT p.dashboard_id FROM panels p
                JOIN dashboards d ON d.id = p.dashboard_id
                JOIN outputs o ON o.id = p.output_id
                JOIN pipelines pl ON pl.id = o.pipeline_id
                WHERE p.dashboard_id = ANY($ids) AND p.kind = 'output' AND p.output_id IS NOT NULL
                  AND #${OutputStanding.Predicate}""".as[String]
        )
        .map(_.map(DashboardId(_)).toSet)
  }

  def isLive(dashboardId: DashboardId, outputId: String): Future[Boolean] =
    liveOutputIds(dashboardId, Vector(outputId)).map(_.contains(outputId))
}
