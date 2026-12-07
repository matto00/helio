package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.Await
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

object SourceRowsFairnessWorkloadSpec {
  /** The evidence line's opening: the label, scenario and the pool values the run used. */
  def evidenceHeader(label: String, scenario: String, fairnessMs: Long, poolBytes: Long): String =
    s"[$label] workload (i) scenario $scenario: pool ${poolBytes / (1024L * 1024L)} MB, fairness $fairnessMs ms,"
}

/** HEL-1987 final-gate CR2, workload (i) (design D5/D9 iv): a whole-pool BACKGROUND group claim (352 MB, up to 30 s) waiting on the ruled pool (`SourceReadLimits.SourceRowsPoolBytes`, with
 *  `SourceReadLimits.SourceRowsFairnessMillis` fairness, or the `HELIO_ROWS_FAIRNESS_MS` override; the evidence line prints the values it ran with) against a trickle of small REQUEST-BOUND claims (39 MB, the default-cap PostgreSQL read, a 10 s bound). Records how long the small claims queue and
 *  whether any is refused at its bound. Gated by `HELIO_ROWS_HEAP_EVIDENCE_PATH` + `HELIO_ROWS_FAIRNESS_SCENARIO` (`a`: the large claim is granted at 8 s, then holds 6 s;
 *  `b`: it times out at 30 s). Real clock, real timers. */
class SourceRowsFairnessWorkloadSpec extends AnyWordSpec with Matchers {

  private val evidencePath = sys.env.get("HELIO_ROWS_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_ROWS_FAIRNESS_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_ROWS_HEAP_LABEL", "AFTER")
  private val Mb           = 1024L * 1024L

  private final case class Small(arrivedMs: Long, waitedMs: Long, granted: Boolean)

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  "The workload evidence header" should {
    "name the fairness and pool values the pool was built with" in {
      val header = SourceRowsFairnessWorkloadSpec.evidenceHeader("AFTER", "a", 2500L, 100L * Mb)
      header should include("fairness 2500 ms")
      header should include("pool 100 MB")
    }
  }

  "Workload (i): a waiting background group claim against a trickle of small request-bound claims" should {
    "record the queueing and refusals of the small claims (gated)" in {
      assume(evidencePath.isDefined && scenario.isDefined, "HELIO_ROWS_HEAP_EVIDENCE_PATH or HELIO_ROWS_FAIRNESS_SCENARIO is not set")
      val fairnessMs = sys.env.get("HELIO_ROWS_FAIRNESS_MS").map(_.toLong).getOrElse(SourceReadLimits.SourceRowsFairnessMillis) // the option numbers vary it
      val pool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, fairnessMs)
      val sc   = scenario.get
      val t0   = System.nanoTime()
      def nowMs = (System.nanoTime() - t0) / 1000000L
      val holderReleaseMs = if (sc == "a") 8000L else 45000L
      val trickleEndMs    = if (sc == "a") 12000L else 44000L
      val stepMs          = if (sc == "a") 250L else 500L
      val results = new ConcurrentLinkedQueue[Small]()
      val holderA = new RowsHold(pool, ClaimBudget.perClaim(5.seconds)); Await.result(holderA.claim(300 * Mb), 5.seconds) shouldBe true
      val largeOutcome = new AtomicReference[String]("pending")
      val large = new Thread(() => {
        val l  = new RowsHold(pool, ClaimBudget.background())
        val ok = Await.result(l.claim(352 * Mb), 60.seconds)
        largeOutcome.set(if (ok) s"granted at $nowMs ms" else s"refused at its 30 s bound, at $nowMs ms")
        if (ok) { Thread.sleep(6000); l.close() }
      }); large.setDaemon(true); large.start()
      val releaser = new Thread(() => { Thread.sleep(holderReleaseMs); holderA.close() }); releaser.setDaemon(true); releaser.start()
      val smalls = (0L to trickleEndMs by stepMs).map { at =>
        val t = new Thread(() => {
          Thread.sleep(math.max(0L, at - nowMs))
          val arrived = nowMs
          val h  = new RowsHold(pool, ClaimBudget.requestDeadline(10.seconds))
          val ok = Await.result(h.claim(39 * Mb), 20.seconds)
          results.add(Small(arrived, nowMs - arrived, ok))
          if (ok) Thread.sleep(200)
          h.close()
        }); t.setDaemon(true); t.start(); t
      }
      smalls.foreach(_.join(90000L))
      large.join(60000L); releaser.join(60000L)
      val all     = results.asScala.toSeq
      val granted = all.filter(_.granted)
      val queued  = granted.filter(_.waitedMs > 1000)
      val refused = all.filterNot(_.granted)
      append(f"${SourceRowsFairnessWorkloadSpec.evidenceHeader(label, sc, fairnessMs, SourceReadLimits.SourceRowsPoolBytes)}%s large claim 352 MB background (30 s): ${largeOutcome.get}%s; ${all.size}%d small 39 MB request-bound claims (10 s bound) every $stepMs%d ms: " +
        f"granted ${granted.size}%d (queued over 1 s: ${queued.size}%d, max wait ${(granted.map(_.waitedMs) :+ 0L).max}%d ms), REFUSED at the 10 s bound ${refused.size}%d (arrivals refused: ${refused.map(_.arrivedMs).minOption.getOrElse(-1L)}%d to ${refused.map(_.arrivedMs).maxOption.getOrElse(-1L)}%d ms); pool in use at the end ${pool.inUse / Mb}%d MB")
    }
  }
}
