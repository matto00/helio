package com.helio.services.pipelines

import com.helio.api.routes.pipelines.PipelineRunRegistry
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineScheduleRepository
import com.helio.testsupport.LiveScheduleSeeds
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.stream.{KillSwitches, Materializer, UniqueKillSwitch}
import org.apache.pekko.stream.scaladsl.{Keep, Sink}
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

/** HEL-2258 D10: who counts as watching, across two backends on one database. Each backend is its own schedule repository
 *  (its own set of live pipelines and its own listener) and, where it matters, its own event registry and scheduler. */
class LiveScheduleWatchSpec extends AnyWordSpec with Matchers with FireTimeRunConfigGateSupport with Eventually {

  private lazy val system                  = ActorSystem[Nothing](Behaviors.empty, "live-watch-spec")
  private implicit lazy val mat: Materializer = Materializer(system.classicSystem)

  override def afterAll(): Unit = {
    system.terminate()
    super.afterAll()
  }

  private final class Backend {
    val woken     = new ConcurrentLinkedQueue[PipelineId]()
    val schedules = new PipelineScheduleRepository(ctx, onChanged = id => { val _ = woken.add(id) })
    val registry  = new PipelineRunRegistry()(system)
    val clock     = new FakeClock(t0)
    val scheduler = new PipelineSchedulerService(
      schedules, pipelineRepo, pipelineStepRepo, pipelineRunRepo, newRunService(), clock, registry = registry
    )

    /** Learns the live schedules, as every tick does. */
    def learn(): Unit = { val _ = await(schedules.listTickCandidatesInternal(clock.now())) }

    def openStream(pid: PipelineId): UniqueKillSwitch =
      registry.subscribe(pid.value).viaMat(KillSwitches.single)(Keep.right).toMat(Sink.ignore)(Keep.left).run()
  }

  private def seeds = new LiveScheduleSeeds(db)

  /** A 5 s schedule due at `t0`, last watched at `watched`. */
  private def liveSchedule(watched: Option[Instant]): (PipelineId, PipelineScheduleId) = {
    cleanDb()
    val owner = seeds.owner("owner")
    val pid   = seeds.pipeline(owner, seeds.dataset(owner, 1))
    val id    = PipelineScheduleId(UUID.randomUUID().toString)
    val created = watched.getOrElse(t0.minusSeconds(3600))
    await(scheduleRepo.upsert(PipelineSchedule(id, pid, ScheduleKind.Interval, "5s", enabled = true, "UTC", Some(t0), None, created, created), owner))
    if (watched.isEmpty) {
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"UPDATE pipeline_schedules SET last_watched_at = NULL WHERE id = ${id.value}"))
    }
    (pid, id)
  }

  private def watchedAt(pid: PipelineId): Option[Instant] = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sql"SELECT last_watched_at FROM pipeline_schedules WHERE pipeline_id = ${pid.value}".as[Option[Timestamp]].head)).map(_.toInstant)
  }

  private def nextRunAt(pid: PipelineId): Option[Instant] = await(scheduleRepo.findByPipelineIdInternal(pid)).flatMap(_.nextRunAt)

  /** The seconds between a claim at `at` of a schedule due then and its stored next time. */
  private def periodClaimedAt(backend: Backend, pid: PipelineId, id: PipelineScheduleId, at: Instant): Long = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"UPDATE pipeline_schedules SET next_run_at = ${Timestamp.from(at)} WHERE id = ${id.value}"))
    val next = await(backend.schedules.claimDue(id, at, at, Some(at.plusSeconds(5)), Some(at.plusSeconds(60)))).flatten.get
    next.getEpochSecond - at.getEpochSecond
  }

  "A live schedule" should {

    "keep its speed while a viewer's stream is open on the other backend" in {
      val (pid, id) = liveSchedule(watched = None)
      val viewerSide = new Backend
      val runnerSide = new Backend
      viewerSide.learn()
      runnerSide.learn()
      periodClaimedAt(runnerSide, pid, id, t0) shouldBe 60

      val stream = viewerSide.openStream(pid)
      eventually(timeout(5.seconds), interval(20.millis))(watchedAt(pid) shouldBe Some(t0))

      periodClaimedAt(runnerSide, pid, id, t0.plusSeconds(60)) shouldBe 5
      stream.shutdown()
    }

    "slow to once a minute only 5 minutes after the last stamp, however short the gaps between streams" in {
      val (pid, id) = liveSchedule(watched = Some(t0))
      val backend = new Backend
      backend.learn()

      // No stream is open at all: the stored stamp alone decides.
      periodClaimedAt(backend, pid, id, t0.plusSeconds(299)) shouldBe 5
      periodClaimedAt(backend, pid, id, t0.plusSeconds(301)) shouldBe 60
    }

    "be stamped again by each tick while the stream stays open, at most every 30 s" in {
      val (pid, _) = liveSchedule(watched = None)
      val backend = new Backend
      backend.learn()
      val stream = backend.openStream(pid)
      eventually(timeout(5.seconds), interval(20.millis))(watchedAt(pid) shouldBe Some(t0))

      backend.clock.set(t0.plusSeconds(20))
      await(backend.scheduler.tickAndAwaitRuns())
      watchedAt(pid) shouldBe Some(t0)
      backend.clock.set(t0.plusSeconds(31))
      await(backend.scheduler.tickAndAwaitRuns())
      watchedAt(pid) shouldBe Some(t0.plusSeconds(31))
      stream.shutdown()
    }

    "be brought forward to its own interval when an idle pipeline is opened, and this backend told" in {
      val (pid, id) = liveSchedule(watched = None)
      val backend = new Backend
      backend.learn()
      periodClaimedAt(backend, pid, id, t0) shouldBe 60 // ran at t0, idle: next at t0 + 60
      backend.clock.set(t0.plusSeconds(20))

      await(backend.schedules.markWatched(Set(pid.value), backend.clock.now()))

      nextRunAt(pid) shouldBe Some(t0.plusSeconds(5))
      backend.woken.asScala.toSeq should contain(pid)
      // A later stamp of a watched one moves nothing.
      backend.woken.clear()
      await(backend.schedules.markWatched(Set(pid.value), t0.plusSeconds(60)))
      backend.woken.asScala shouldBe empty
    }

    // D16: behind a proxy that holds streams back the page reads this route instead.
    "be stamped by a read of the pipeline's latest run, also before it has one, and not by a stranger's" in {
      val (pid, _) = liveSchedule(watched = None)
      val backend = new Backend
      backend.learn()
      val runs  = newRunService(liveSchedules = backend.schedules)
      val owner = AuthenticatedUser(await(pipelineRepo.findByIdInternal(pid)).get.ownerId)

      await(runs.latestRun(pid, AuthenticatedUser(UserId(UUID.randomUUID().toString)))).isLeft shouldBe true
      watchedAt(pid) shouldBe None
      await(runs.latestRun(pid, owner)).isLeft shouldBe true // no run yet
      watchedAt(pid) should not be empty
    }

    "cost no statement to stamp where this backend knows of no live schedule" in {
      val (pid, _) = liveSchedule(watched = None)
      val backend = new Backend // never learned

      await(backend.schedules.markWatched(Set(pid.value), t0))

      watchedAt(pid) shouldBe None
    }
  }
}
