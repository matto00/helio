package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, RowsHold, RowsUnit, WeightedReadPool}
import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.Paths
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.util.{Failure, Try}

/** HEL-1987 design D4a (evaluation-1 item 1): workload (c)'s shape on an IDLE injected pool: two 25,000-row SQL roots (claim 192 MB, real in-flight
 *  144 MB while reading, 112 MB kept) and two paged 5,000-row REST roots (claim 40 MB, real 28 MB). Their claims sum to 464 MB, so the run's group
 *  claim is capped at the whole 352 MB pool; every root must still be admitted whole on an otherwise idle pool, whatever order the roots open in.
 *  The loaders are fakes that charge exactly like the real drivers do (reserve plus rows, non-waiting; the reserve refunded at the end). */
class SourceRowsGroupAllotmentSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val Mb    = 1024L * 1024L
  private val now   = Instant.now()
  private val owner = UserId("00000000-0000-0000-0000-000000000001")
  private val pipeline = Pipeline(PipelineId("p"), "pipe", None, None, now, now, owner)

  /** name -> (claim, in-flight charge while reading, kept after the read, read time) */
  private val shapes: Map[String, (Long, Long, Long, Long)] = Map(
    "sql1"  -> ((192 * Mb, 144 * Mb, 112 * Mb, 600L)),
    "sql2"  -> ((192 * Mb, 144 * Mb, 112 * Mb, 600L)),
    "rest1" -> ((40 * Mb, 28 * Mb, 28 * Mb, 100L)),
    "rest2" -> ((40 * Mb, 28 * Mb, 28 * Mb, 100L))
  )

  private val noStepRepo: PipelineStepRepository = new PipelineStepRepository(null) {
    override def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] = Future.successful(Map.empty)
  }

  private def source(name: String) = DatasetSource(DataSourceId(name), name, owner, now, now)

  /** How long a fake root "reads": by default its shape's sleep; a case replaces it with latches so the COMPLETION ORDER is controlled, not scheduled. */
  private def sleepGate(name: String, ms: Long): Future[Unit] = Future(Thread.sleep(ms))

  private def engineOver(pool: WeightedReadPool, gateOf: (String, Long) => Future[Unit] = sleepGate) = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))) {
    override protected[engine] def rowsPool: WeightedReadPool = pool
    override def preRead(ds: DataSource, repo: DataSourceRepository): Future[Option[PreRead]] = Future.successful(None)
    override def rootClaim(ds: DataSource, pre: Option[PreRead]): Long = shapes(ds.name)._1
    override def loadRowsWithStats(ds: DataSource, repo: DataSourceRepository, pagingSink: PagingSink, hold: RowsHold, pre: Option[PreRead]) = {
      val (claim, inFlight, kept, ms) = shapes(ds.name)
      RowsUnit.run(hold, claim) { acct =>
        if (!acct.charge(inFlight)) Future.successful(Left(SourceReadLimits.SourceRowsBusyMessage))
        else gateOf(ds.name, ms).map { _ => acct.refund(inFlight - kept); Right((Seq[Row](Map("v" -> 1)), SourceReadStats(truncated = false, availableRowCount = None))) }
      }.flatMap {
        case Right(v)  => Future.successful(v)
        case Left(msg) => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(ds.name, msg), busy = true))
      }
    }
  }

  private def runC(order: Seq[String]): Try[PipelineExecutionOutcome] = {
    val pool    = new WeightedReadPool(352 * Mb, SourceReadLimits.SourceRowsFairnessMillis)
    val backend = new InProcessExecutionBackend(engineOver(pool), noStepRepo)
    val roots   = order.map(n => (n, source(n))).toVector
    val r = Try(Await.result(
      backend.execute(pipeline, roots, Vector.empty, null, new AssertionSink, new TruncationSink(ClaimBudget.perClaim(5.seconds)), retain = order.map(n => RootKey(n): NodeKey).toSet),
      30.seconds))
    withClue("the pool is clean after the run: ")(pool.inUse shouldBe 0L)
    r
  }

  /** A run whose roots read until the test completes their latch, in the order the case names (a gap between them): the COMPLETION ORDER is controlled. */
  private def runLatched(finishOrder: Seq[String], budget: ClaimBudget = ClaimBudget.perClaim(10.seconds), gapMs: Long = 200L): (Try[PipelineExecutionOutcome], Double, Map[String, Long]) = {
    val names   = Seq("sql1", "sql2", "rest1", "rest2")
    val gates   = names.map(_ -> Promise[Unit]()).toMap
    val readDone = new ConcurrentHashMap[String, Long]() // when each root's read ended (nanoTime)
    val pool    = new WeightedReadPool(352 * Mb, SourceReadLimits.SourceRowsFairnessMillis)
    val backend = new InProcessExecutionBackend(engineOver(pool, (n, _) => gates(n).future.map { _ => readDone.put(n, System.nanoTime()); () }), noStepRepo)
    val f = backend.execute(pipeline, names.map(n => (n, source(n))).toVector, Vector.empty, null, new AssertionSink, new TruncationSink(budget), retain = names.map(n => RootKey(n): NodeKey).toSet)
    val t0     = System.nanoTime()
    @volatile var doneAt = -1.0
    f.onComplete(_ => doneAt = (System.nanoTime() - t0) / 1e9)
    finishOrder.foreach { n => Thread.sleep(gapMs); gates(n).trySuccess(()) }
    Thread.sleep(gapMs)
    names.foreach(n => gates(n).trySuccess(())) // whatever is left finishes now, so nothing hangs
    val r = Try(Await.result(f, 30.seconds))
    Thread.sleep(50)
    withClue("the pool is clean after the run: ")(pool.inUse shouldBe 0L)
    (r, doneAt, readDone.asScala.toMap)
  }

  "Workload (c) with the COMPLETION ORDER controlled by latches" should {
    for ((label, order) <- Seq("sql2 finishes before sql1" -> Seq("sql2", "sql1"), "sql1 finishes before sql2" -> Seq("sql1", "sql2"),
                               "both REST roots finish before both SQL roots" -> Seq("rest1", "rest2", "sql1", "sql2"))) {
      s"be admitted whole when $label" in {
        runLatched(order)._1 match {
          case Failure(e) => fail(s"refused on an idle pool: ${e.getMessage}")
          case _          => succeed
        }
      }
    }
  }

  "A queued root's in-unit wait" should {
    "end in the curated busy refusal at the unit's claim budget, not wait for a slow sibling (evaluation-2 CR2)" in {
      // sql1 reads for the whole case; the group is capped (464 MB of claims over 352 MB), so sql2 cannot start before sql1 ends. 500 ms of budget.
      val (r, took, _) = runLatched(Seq("sql1"), budget = ClaimBudget.requestDeadline(500.millis), gapMs = 2000L)
      r match {
        case Failure(e: SourceReadLimitException) => e.busy shouldBe true; e.getMessage should include(SourceReadLimits.SourceRowsBusyMessage)
        case other                                => fail(s"expected a busy refusal at the budget, got $other")
      }
      took should be > 0.0
      took should be < 1.5 // refused at about 0.5 s; a sibling-bound wait would run on to the slow sibling's end (2 s)
    }

    "NOT be bounded for a BACKGROUND unit: the queued large root waits for a sibling slower than the per-claim bound and the run succeeds (owner ruling C)" in {
      // the background per-claim bound is 300 ms here; sql1 (the sibling) reads for 1.5 s; no HTTP request waits, so sql2 simply waits for it
      val (r, took, _) = runLatched(Seq("sql1"), budget = ClaimBudget.perClaim(300.millis), gapMs = 1500L)
      r match {
        case Failure(e) => fail(s"a background run must wait for its slow sibling, got ${e.getMessage}")
        case _          => succeed
      }
      took should be >= 1.4 // it really waited for the slow sibling
    }
  }

  "A small queued root" should {
    "start ahead of a large head that does not fit, and succeed while the large root waits (owner ruling C)" in {
      // sql1 (192 MB) runs; sql2 (192 MB) is the head of the queue and does not fit the 160 MB left; both REST roots (40 MB) fit and must not queue behind it.
      val (r, _, readDone) = runLatched(Seq("rest1", "rest2", "sql1", "sql2"), budget = ClaimBudget.requestDeadline(10.seconds), gapMs = 300L)
      r match {
        case Failure(e) => fail(s"refused: ${e.getMessage}")
        case _          => succeed
      }
      withClue(s"read-end times $readDone: ") {
        readDone("rest1") should be < readDone("sql1") // the REST root read WHILE the large root was still running, not after the head started
        readDone("rest2") should be < readDone("sql1")
      }
    }
  }

  "Workload (c) on an idle 352 MB pool" should {
    for (order <- Seq(Seq("sql1", "sql2", "rest1", "rest2"), Seq("rest1", "rest2", "sql1", "sql2"), Seq("sql1", "rest1", "sql2", "rest2"), Seq("rest1", "sql1", "rest2", "sql2"))) {
      s"be admitted whole, never refused busy, with the roots in the order ${order.mkString(", ")}" in {
        val r = runC(order)
        r match {
          case Failure(e) => fail(s"refused on an idle pool: ${e.getMessage}")
          case _          => succeed
        }
      }
    }

    "be admitted whole five times in a row" in {
      (1 to 5).foreach { i => withClue(s"repetition $i: ")(runC(Seq("sql1", "sql2", "rest1", "rest2")).isSuccess shouldBe true) }
    }
  }
}
