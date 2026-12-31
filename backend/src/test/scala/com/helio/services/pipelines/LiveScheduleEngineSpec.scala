package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.pipelines.TickCandidate
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.collection.mutable
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-2258 D4/D5: the timing and the places of live schedules, on a clock the test moves. The port is an in-memory
 *  stand-in for the claim; the real statement is covered by `LiveScheduleRunSpec` and `PipelineSchedulerClaimSpec`. */
class LiveScheduleEngineSpec extends AnyWordSpec with Matchers {

  private val t0 = Instant.parse("2026-03-01T00:00:00Z")

  /** One backend: a clock, the schedule rows, and the runs it has started (held until the test ends them). */
  private final class Backend(config: LiveScheduleConfig = LiveScheduleConfig.Defaults) {
    private var now = t0
    val rows        = mutable.LinkedHashMap.empty[PipelineId, TickCandidate]
    val openRuns    = mutable.Map.empty[PipelineId, Promise[Unit]]
    val starts      = mutable.Buffer.empty[(String, Long)] // pipeline, seconds after t0
    val claims      = mutable.Buffer.empty[String]
    /** A run of this pipeline is open on another backend. */
    val openElsewhere = mutable.Set.empty[PipelineId]
    var holdRuns      = false

    private val clock: Clock = () => now
    private val work         = mutable.Buffer.empty[Future[LiveScheduleEngine.Event]]

    private val port = new LiveSchedulePort {
      def read(pipelineId: PipelineId) = Future.successful(rows.get(pipelineId))
      def arm(schedule: PipelineSchedule, next: Instant) = {
        rows.get(schedule.pipelineId).foreach { row =>
          if (row.schedule.nextRunAt.isEmpty) store(row, Some(next))
        }
        Future.successful(rows.get(schedule.pipelineId))
      }
      def claim(id: PipelineScheduleId, expected: Instant, at: Instant, next: Instant, idleNext: Instant) = {
        val pid = PipelineId(id.value)
        claims += id.value
        val row = rows.get(pid).filter(r => r.schedule.nextRunAt.contains(expected) && !expected.isAfter(at))
        Future.successful(row.filterNot(_ => openRuns.contains(pid) || openElsewhere(pid)).map { r =>
          store(r, Some(next))
          Some(next)
        })
      }
      def run(schedule: PipelineSchedule) = {
        val pid = schedule.pipelineId
        starts += pid.value -> (now.getEpochSecond - t0.getEpochSecond)
        val done = Promise[Unit]()
        openRuns(pid) = done
        if (!holdRuns) finish(pid)
        done.future
      }
    }

    private val engine = new LiveScheduleEngine(port, clock, config, work += _)(ExecutionContext.parasitic)

    private def store(row: TickCandidate, next: Option[Instant]): Unit =
      rows(row.schedule.pipelineId) = row.copy(schedule = row.schedule.copy(nextRunAt = next))

    /** Schedule id and pipeline id are the same string, so the port can find a row by either. */
    def add(name: String, owner: String = "o1", nextInSeconds: Option[Long] = Some(0), expression: String = "5s"): PipelineId = {
      val pid = PipelineId(name)
      val schedule = PipelineSchedule(PipelineScheduleId(name), pid, ScheduleKind.Interval, expression, enabled = true, "UTC",
        nextInSeconds.map(t0.plusSeconds), None, t0, t0)
      rows(pid) = TickCandidate(schedule, UserId(owner), isLive = true)
      pid
    }

    def send(event: LiveScheduleEngine.Event): Unit = { engine.handle(event); drain() }
    def tick(): Unit                                = send(LiveScheduleEngine.Sync(rows.values.toVector))

    private def drain(): Unit = {
      var next = work.indexWhere(_.isCompleted)
      while (next >= 0) {
        engine.handle(work.remove(next).value.get.get)
        next = work.indexWhere(_.isCompleted)
      }
    }

    def finish(pid: PipelineId): Unit = {
      openRuns.remove(pid).foreach(_.success(()))
      drain()
    }

    /** Moves the clock to `seconds` after t0, waking the engine at every time it asked for on the way. */
    def runTo(seconds: Double): Unit = {
      val target = t0.plusMillis((seconds * 1000).toLong)
      var wake   = engine.nextWakeAt.filterNot(_.isAfter(target))
      while (wake.isDefined) {
        now = wake.get
        send(LiveScheduleEngine.Wake)
        wake = engine.nextWakeAt.filterNot(_.isAfter(target))
      }
      now = target
    }

    /** Moves the clock without waking the engine on the way, as a late timer would. */
    def jumpTo(seconds: Double): Unit = {
      now = t0.plusMillis((seconds * 1000).toLong)
      send(LiveScheduleEngine.Wake)
    }

    def startedAt(pid: PipelineId): Seq[Long] = starts.collect { case (name, at) if name == pid.value => at }.toSeq
    def nextInSeconds(pid: PipelineId): Long  = rows(pid).schedule.nextRunAt.get.getEpochSecond - t0.getEpochSecond
  }

  "A live schedule" should {

    "start at its due times" in {
      val backend = new Backend
      val pid     = backend.add("p", nextInSeconds = Some(5))
      backend.tick()
      backend.runTo(20)

      backend.startedAt(pid) shouldBe Seq(5, 10, 15, 20)
    }

    "keep to its times when a wake is late, without drifting" in {
      val backend = new Backend
      val pid     = backend.add("p")
      backend.tick()
      backend.jumpTo(7) // the 5 s time, two seconds late

      backend.nextInSeconds(pid) shouldBe 10
    }

    "wait for a run slower than its interval, then start once, without replaying the missed times" in {
      val backend = new Backend
      backend.holdRuns = true
      val pid = backend.add("p")
      backend.tick()
      backend.runTo(17)
      backend.startedAt(pid) shouldBe Seq(0)

      backend.finish(pid)
      backend.startedAt(pid) shouldBe Seq(0, 17)
      backend.nextInSeconds(pid) shouldBe 22
    }

    "get a first time, and no run, when it has none yet" in {
      val backend = new Backend
      val pid     = backend.add("p", nextInSeconds = None)
      backend.tick()

      backend.starts shouldBe empty
      backend.nextInSeconds(pid) shouldBe 5
      backend.runTo(5)
      backend.startedAt(pid) shouldBe Seq(5)
    }

    "try again after a second while a run of its pipeline is open elsewhere" in {
      val backend = new Backend
      val pid     = backend.add("p")
      backend.openElsewhere += pid
      backend.tick()
      backend.runTo(2)
      backend.claims should have size 3

      backend.openElsewhere -= pid
      backend.runTo(3)
      backend.startedAt(pid) shouldBe Seq(3)
    }

    "follow the stored time when another backend claimed it" in {
      val backend = new Backend
      val pid     = backend.add("p", nextInSeconds = Some(5))
      backend.tick()
      // The other backend claims the 5 s occurrence and stores the next one.
      backend.add("p", nextInSeconds = Some(10))
      backend.runTo(10)

      backend.startedAt(pid) shouldBe Seq(10)
      backend.claims should have size 2
    }

    "be forgotten when it is no longer in the tick's list, or a write removed it" in {
      val backend = new Backend
      backend.add("p", nextInSeconds = Some(5))
      val other = backend.add("q", nextInSeconds = Some(5))
      backend.tick()
      backend.rows.remove(PipelineId("p"))
      backend.tick()
      backend.rows.remove(other)
      backend.send(LiveScheduleEngine.Changed(other))
      backend.runTo(30)

      backend.claims shouldBe empty
    }

    "be learned from a write on this backend" in {
      val backend = new Backend
      val pid     = backend.add("p", nextInSeconds = Some(5))
      backend.send(LiveScheduleEngine.Changed(pid))
      backend.runTo(5)

      backend.startedAt(pid) shouldBe Seq(5)
    }
  }

  "The places for live runs" should {

    "be taken before claiming, so a schedule without one stays unclaimed, and go to the oldest due first" in {
      val backend = new Backend
      backend.holdRuns = true
      val pids = Vector(-1L, -2L, -3L, -5L, -4L).zipWithIndex.map { case (due, i) => backend.add(s"p$i", nextInSeconds = Some(due)) }
      backend.tick()

      backend.claims shouldBe Seq("p3", "p4", "p2")
      backend.nextInSeconds(pids(1)) shouldBe -2
      backend.finish(pids(3))
      backend.claims.drop(3) shouldBe Seq("p1")
    }

    "be counted per owner, so one owner's slow runs do not delay another's" in {
      val backend = new Backend
      backend.holdRuns = true
      (1 to 4).foreach(i => backend.add(s"slow$i", owner = "slow"))
      val other = backend.add("fast", owner = "fast", nextInSeconds = Some(5))
      backend.tick()
      backend.runTo(5)

      backend.startedAt(other) shouldBe Seq(5)
      backend.claims.count(_.startsWith("slow")) shouldBe 3
    }

    "be limited for the backend as a whole" in {
      val backend = new Backend(LiveScheduleConfig.Defaults.copy(runsPerBackend = 2))
      backend.holdRuns = true
      Vector("a", "b", "c").foreach(name => backend.add(name, owner = name))
      backend.tick()

      backend.claims shouldBe Seq("a", "b")
    }
  }
}
