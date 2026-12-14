package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, ReadOnlySqlGuard, RowsHold, WeightedReadPool}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Failure, Try}

/** HEL-2122 (design D3 g-i): a run's ONE group claim must not be taken (or waited for) when a SQL root's stored query is guard-refused. Entry point under
 *  test: `InProcessExecutionBackend.execute`, which real runs, dry runs, step/Output previews and backfill all go through. The host is never reached. */
class SqlGuardBeforeRunClaimSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val KiB   = 1024L
  private val now   = Instant.now()
  private val owner = UserId("00000000-0000-0000-0000-000000000001")
  private val pipeline = Pipeline(PipelineId("p"), "pipe", None, None, now, now, owner)
  private val Refused  = "DELETE FROM t"

  private def sqlRoot(query: String) =
    SqlSource(DataSourceId("s1"), "orders", owner, now, now, SqlSourceConfig("postgresql", "localhost", 1, "db", "u", "p", query))

  private val repo: DataSourceRepository = new DataSourceRepository(null)
  private val noStepRepo: PipelineStepRepository = new PipelineStepRepository(null) {
    override def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] = Future.successful(Map.empty)
  }

  private def run(pool: WeightedReadPool, query: String, budget: ClaimBudget) = {
    val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))) {
      override protected[engine] def rowsPool: WeightedReadPool = pool
    }
    new InProcessExecutionBackend(engine, noStepRepo)
      .execute(pipeline, Vector(("r1", sqlRoot(query))), Vector.empty, repo, new AssertionSink, new TruncationSink(budget), retain = Set(RootKey("r1"): NodeKey))
  }

  private def filled(): (WeightedReadPool, RowsHold) = {
    val pool   = new WeightedReadPool(64 * KiB)
    val filler = new RowsHold(pool, ClaimBudget.perClaim(30.seconds))
    require(Await.result(filler.claim(pool.capacity), 5.seconds), "the filler could not take the pool")
    (pool, filler)
  }

  private def failure(f: Future[_]): Throwable = Try(Await.result(f, 15.seconds)) match {
    case Failure(e) => e
    case other      => fail(s"expected the run to fail, got $other")
  }

  private def guardMessage: String = ReadOnlySqlGuard.check(Refused, "postgresql").left.getOrElse(fail("the guard must refuse the query"))

  "(g) a run whose SQL root's query is guard-refused, on a full pool" should {
    "fail at once with the guard's message as an IllegalArgumentException and take no group claim" in {
      val (pool, filler) = filled()
      try {
        val t0 = System.nanoTime()
        val e  = failure(run(pool, Refused, ClaimBudget.requestDeadline(4.seconds)))
        ((System.nanoTime() - t0) / 1e6) should be < 2000.0
        e.getClass shouldBe classOf[IllegalArgumentException]
        e.getMessage shouldBe guardMessage
        pool.waiting shouldBe 0
        pool.inUse shouldBe 64 * KiB
      } finally filler.close()
    }
  }

  "(h) PARITY: the same run on an EMPTY pool" should {
    "fail with the same exception type and message" in {
      val pool = new WeightedReadPool(64 * KiB)
      val e    = failure(run(pool, Refused, ClaimBudget.requestDeadline(4.seconds)))
      e.getClass shouldBe classOf[IllegalArgumentException]
      e.getMessage shouldBe guardMessage
      pool.inUse shouldBe 0L
    }
  }

  "(i) CONTROL: an accepted SQL root on a full pool" should {
    "still fail busy after the budget" in {
      val (pool, filler) = filled()
      try {
        val e = failure(run(pool, "SELECT 1", ClaimBudget.requestDeadline(1.second)))
        e match {
          case s: SourceReadLimitException => s.busy shouldBe true; s.getMessage shouldBe SourceReadLimits.SourceRowsBusyMessage
          case other                       => fail(s"expected a busy refusal, got $other")
        }
        pool.waiting shouldBe 0
      } finally filler.close()
    }
  }
}
