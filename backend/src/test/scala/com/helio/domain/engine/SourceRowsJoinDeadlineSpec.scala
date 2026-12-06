package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, RowsHold, WeightedReadPool}
import com.helio.domain.model._
import com.helio.domain.steps.{JoinConfig, JoinStep, SecondaryInput}
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Failure, Try}

/** HEL-1987 task 2.6, skeptic design-5 note 1: the two-join case. The ROOT's claim is admitted at once (an empty dataset, claim 0); the first join's
 *  secondary fits once a filler leaves, the second join's secondary NEVER fits (a permanent holder). One shared request deadline bounds the whole walk:
 *  the busy refusal arrives at the deadline, not a second full wait later (per-claim waits would add the first claim's wait on top: red under that
 *  mutation). The budget is 1 s here; production's is 10 s under Pekko's 20 s request timeout (the deadline is the same object). */
class SourceRowsJoinDeadlineSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val now   = Instant.now()
  private val owner = UserId("00000000-0000-0000-0000-000000000001")
  private val pipeline = Pipeline(PipelineId("p"), "pipe", None, None, now, now, owner)

  private def dataset(name: String) = DatasetSource(DataSourceId(name), name, owner, now, now)

  private def rowsObject(n: Int): JsObject =
    JsObject("columns" -> JsArray(JsObject("name" -> JsString("k"), "type" -> JsString("string"))),
             "rows" -> JsArray((0 until n).map(i => JsArray(JsString(s"key-$i"))).toVector))

  private val objs = Map("root" -> rowsObject(0), "s1" -> rowsObject(10), "s2" -> rowsObject(200))

  private val repo: DataSourceRepository = new DataSourceRepository(null) {
    override def readDatasetRows(id: DataSourceId): Future[Option[JsObject]] = Future.successful(objs.get(id.value))
    override def findByIdInternal(id: DataSourceId): Future[Option[DataSource]] = Future.successful(objs.get(id.value).map(_ => dataset(id.value)))
  }

  private val noStepRepo: PipelineStepRepository = new PipelineStepRepository(null) {
    override def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] = Future.successful(Map.empty)
  }

  private def joinStep(id: String, secondary: String, parent: Option[String]): PipelineStep =
    JoinStep(PipelineStepId(id), pipeline.id, 0, JoinConfig(SecondaryInput.Source(secondary), "k", "inner"), now, now, parent.map(PipelineStepId(_)))

  "A request-bound walk with two joins" should {
    "fail its second secondary claim at the SHARED deadline, not a full wait after the first claim's" in {
      val probe = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))
      val e1    = probe.preReadClaim(dataset("s1"), PreRead.DatasetRows(Some(objs("s1"))))
      val e2    = probe.preReadClaim(dataset("s2"), PreRead.DatasetRows(Some(objs("s2"))))
      e1 should be < e2
      probe.preReadClaim(dataset("root"), PreRead.DatasetRows(Some(objs("root")))) shouldBe 0L

      val permanent = 1000L
      val pool      = new WeightedReadPool(permanent + e2 - 1) // after the filler leaves, e2 - 1 is free: s1 fits, s2 never does
      val engine    = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), rowsPoolOverride = pool)
      val holdB     = new RowsHold(pool, ClaimBudget.perClaim(5.seconds)); Await.result(holdB.claim(permanent), 3.seconds) shouldBe true
      val fillerA   = new RowsHold(pool, ClaimBudget.perClaim(5.seconds)); Await.result(fillerA.claim(e2 - 1), 3.seconds) shouldBe true
      pool.inUse shouldBe pool.capacity

      val j1 = joinStep("j1", "s1", None)
      val j2 = joinStep("j2", "s2", Some("j1"))
      val budget = ClaimBudget.requestDeadline(1.second)
      val t0 = System.nanoTime()
      val f  = new InProcessExecutionBackend(engine, noStepRepo)
        .execute(pipeline, Vector(("root", dataset("root"))), Vector(j1, j2), repo, new AssertionSink, new TruncationSink(budget), retain = Set(StepKey("j2")))
      Thread.sleep(600)
      fillerA.close() // s1's claim is granted now, at 0.6 s; the pool then holds only the permanent holder and s2 can never fit
      val r = Try(Await.result(f, 10.seconds))
      val took = (System.nanoTime() - t0) / 1e9
      r match {
        case Failure(e) =>
          Iterator.iterate[Throwable](e)(_.getCause).takeWhile(_ != null).collectFirst { case l: SourceReadLimitException => l } match {
            case Some(l) => l.busy shouldBe true; l.getMessage should include(SourceReadLimits.SourceRowsBusyMessage)
            case None    => fail(s"expected a busy SourceReadLimitException, got $e")
          }
        case other => fail(s"expected a refusal, got $other")
      }
      took should be >= 0.9      // it waited for the deadline, not less
      took should be < 1.35      // one shared 1 s deadline, not 0.6 s + a second full 1 s wait (about 1.6 s under per-claim waits)
      holdB.close(); pool.inUse shouldBe 0L
    }
  }
}
