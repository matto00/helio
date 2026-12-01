package com.helio.testsupport

import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.dashboards.{DashboardWriteGuard, DashboardWriteSite}
import org.postgresql.util.PSQLException
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1889: runs one armed racer inside a covered write's transaction, exactly where the grant re-check happens, then
 *  delegates to the production check. Mirrors `RaceLocks` (HEL-1707).
 *
 *  Before the racer, an optional lock probe runs on `superDb` (never the write's pool): each statement must fail with
 *  SQLSTATE 55P03 (`FOR UPDATE NOWAIT` on a row the write already holds), which proves the write's lock is taken before
 *  the guard runs. The probe outcome is recorded apart from `fired`, and the racer still runs whatever the probe saw, so
 *  a probe that fails some other way cannot pass a test as "refused". */
final class RaceDashboardGuard(superDb: () => JdbcBackend.Database) extends DashboardWriteGuard {

  private case class Armed(site: DashboardWriteSite, probes: Seq[String], racer: () => Future[Any])
  @volatile private var queue: Vector[Armed] = Vector.empty
  @volatile private var firedCountVar: Int = 0
  @volatile private var probeOutcomesVar: Vector[String] = Vector.empty

  def arm(site: DashboardWriteSite, probes: Seq[String] = Nil)(racer: => Future[Any]): Unit = {
    firedCountVar = 0; probeOutcomesVar = Vector.empty
    queue = Vector(Armed(site, probes, () => racer))
  }

  /** HEL-1898: one racer per successive call of `site` (the layout compare-and-set retries, each of which asks the guard
   *  again): the first call runs the first racer, the second call the second. */
  def armSequence(site: DashboardWriteSite)(racers: (() => Future[Any])*): Unit = {
    firedCountVar = 0; probeOutcomesVar = Vector.empty
    queue = racers.toVector.map(r => Armed(site, Nil, r))
  }
  def disarm(): Unit = { queue = Vector.empty; firedCountVar = 0; probeOutcomesVar = Vector.empty }

  def fired: Boolean = firedCountVar > 0
  /** How many armed racers have run. */
  def firedCount: Int = firedCountVar
  /** One entry per probe statement: `55P03` when the lock was held, `acquired` when it was not, `error: ...` otherwise. */
  def probeOutcomes: Vector[String] = probeOutcomesVar

  private def probe(sqlText: String)(implicit ec: ExecutionContext): Future[String] =
    superDb().run(sql"#$sqlText".as[Int].transactionally).map(_ => s"acquired: $sqlText").recover {
      case e: PSQLException if e.getSQLState == "55P03" => "55P03"
      case other                                       => s"error: $other"
    }

  /** Everything runs inside the DBIO (a `flatMap` of a constant), never when the DBIO is built: the repositories compose
   *  `guard.require(...)` eagerly, so a side effect at construction time would run the racer before the write's locks. */
  def require(site: DashboardWriteSite, dashboardId: String, actor: AuthenticatedUser)(implicit ec: ExecutionContext): DBIO[Unit] =
    DBIO.successful(()).flatMap { _ =>
      queue.headOption.filter(_.site == site) match {
        case Some(a) =>
          queue = queue.tail
          val run = a.probes.foldLeft(Future.successful(Vector.empty[String])) { (acc, q) => acc.flatMap(done => probe(q).map(done :+ _)) }
            .flatMap { outcomes => probeOutcomesVar = outcomes; a.racer() }
            .map { _ => firedCountVar += 1 }
          DBIO.from(run).flatMap(_ => DashboardWriteGuard.Enforced.require(site, dashboardId, actor))
        case None => DashboardWriteGuard.Enforced.require(site, dashboardId, actor)
      }
    }
}
