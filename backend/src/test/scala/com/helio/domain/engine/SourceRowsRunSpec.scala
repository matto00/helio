package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, RowsHold, WeightedReadPool}
import com.helio.domain.model._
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

/** HEL-1987 task 2.5: a run's rows unit in the engine (design D4, D5, D12.3): one group claim for every root before any root starts, file and dataset
 *  roots pre-read and folded into it (so a dataset-only run WAITS under contention like its sample would), nothing held after any outcome. An
 *  injected pool through the engine's `rowsPool` seam; datasets are the file-kind root (the repository is a stub). */
class SourceRowsRunSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val KiB  = 1024L
  private val now  = Instant.now()
  private val owner = UserId("00000000-0000-0000-0000-000000000001")

  private def dataset(name: String) = DatasetSource(DataSourceId(name), name, owner, now, now)
  private val pipeline = Pipeline(PipelineId("p"), "pipe", None, None, now, now, owner)

  /** A dataset of `rows` rows of 20 short cells: its claim is `restRowBytes` of its row arrays. */
  private def datasetObject(rows: Int): JsObject =
    JsObject(
      "columns" -> JsArray((0 until 20).map(c => JsObject("name" -> JsString(s"c$c"), "type" -> JsString("string"))).toVector),
      "rows" -> JsArray((0 until rows).map(r => JsArray((0 until 20).map(c => JsString(s"r${r}c$c")).toVector)).toVector)
    )

  private def repoOf(objs: Map[String, JsObject]): DataSourceRepository = new DataSourceRepository(null) {
    override def readDatasetRows(id: DataSourceId): Future[Option[JsObject]] = Future.successful(objs.get(id.value))
  }

  /** No steps, so no step belongs to any root: the multi-root lookup needs no database. */
  private val noStepRepo: PipelineStepRepository = new PipelineStepRepository(null) {
    override def rootIdsOf(pipelineId: PipelineId): Future[Map[PipelineStepId, PipelineRootId]] = Future.successful(Map.empty)
  }

  private def engineOver(pool: WeightedReadPool) = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))) {
    override protected[engine] def rowsPool: WeightedReadPool = pool
  }

  private def run(pool: WeightedReadPool, roots: Seq[String], objs: Map[String, JsObject], budget: ClaimBudget) = {
    val engine = engineOver(pool)
    new InProcessExecutionBackend(engine, noStepRepo)
      .execute(pipeline, roots.map(n => (n, dataset(n))).toVector, Vector.empty, repoOf(objs), new AssertionSink, new TruncationSink(budget),
        retain = roots.map(n => RootKey(n): NodeKey).toSet)
  }

  private def exact(obj: JsObject): Long = engineOver(new WeightedReadPool(1L)).preReadClaim(dataset("x"), PreRead.DatasetRows(Some(obj)))

  private def holdAll(pool: WeightedReadPool): RowsHold = {
    val h = new RowsHold(pool, ClaimBudget.perClaim(5.seconds)); Await.result(h.claim(pool.capacity), 3.seconds) shouldBe true; h
  }

  "A run's rows unit" should {
    "make a dataset-only run wait under contention and succeed when capacity frees, never failing at once" in {
      val obj    = datasetObject(50)
      val pool   = new WeightedReadPool(exact(obj) + 1024)
      val holder = holdAll(pool)
      val t0     = System.nanoTime()
      val f      = run(pool, Seq("d1"), Map("d1" -> obj), ClaimBudget.perClaim(5.seconds))
      Thread.sleep(400)
      f.isCompleted shouldBe false // waiting, not refused at once
      holder.close()
      Await.result(f, 10.seconds).rows should have size 50
      ((System.nanoTime() - t0) / 1e6) should be >= 350.0
      pool.inUse shouldBe 0L
    }

    "fail a waiting dataset-only run busy only after the bound" in {
      val obj    = datasetObject(50)
      val pool   = new WeightedReadPool(exact(obj) + 1024)
      val holder = holdAll(pool)
      val t0     = System.nanoTime()
      val r      = Try(Await.result(run(pool, Seq("d1"), Map("d1" -> obj), ClaimBudget.perClaim(500.millis)), 10.seconds))
      r match {
        case Failure(e: SourceReadLimitException) => e.busy shouldBe true; e.getMessage shouldBe SourceReadLimits.SourceRowsBusyMessage
        case other                                => fail(s"expected a busy refusal, got $other")
      }
      ((System.nanoTime() - t0) / 1e6) should be >= 450.0
      holder.close(); pool.inUse shouldBe 0L; pool.waiting shouldBe 0
    }

    "take ONE group claim for all roots: two roots that together exceed the pool never hold one while waiting for the other" in {
      val obj  = datasetObject(50)
      val pool = new WeightedReadPool(exact(obj) + 1024) // each root fits, both together do not
      val t0   = System.nanoTime()
      val r    = Try(Await.result(run(pool, Seq("d1", "d2"), Map("d1" -> obj, "d2" -> obj), ClaimBudget.perClaim(5.seconds)), 10.seconds))
      r match {
        case Failure(e: SourceReadLimitException) => e.busy shouldBe true
        case other                                => fail(s"expected an immediate busy refusal, got $other")
      }
      ((System.nanoTime() - t0) / 1e6) should be < 2000.0 // refused at once: the group is the whole pool, the second root's charge is a non-waiting grow
      pool.inUse shouldBe 0L; pool.waiting shouldBe 0
    }

    "admit a two-root run whose roots fit together, and hold nothing once the walk starts" in {
      val obj  = datasetObject(20)
      val pool = new WeightedReadPool(2 * exact(obj) + 1024)
      val out  = Await.result(run(pool, Seq("d1", "d2"), Map("d1" -> obj, "d2" -> obj), ClaimBudget.perClaim(2.seconds)), 10.seconds)
      out.rows should have size 20
      pool.inUse shouldBe 0L
    }

    "release everything after a root failure" in {
      val pool = new WeightedReadPool(1000 * KiB)
      val obj  = datasetObject(20)
      // d2 has no row in the repository stub: its dataset read yields `None`, an empty root; d1 is fine. Then a missing step repo lookup is not needed: no steps.
      Await.result(run(pool, Seq("d1", "d2"), Map("d1" -> obj), ClaimBudget.perClaim(2.seconds)), 10.seconds).rows should have size 20
      pool.inUse shouldBe 0L
      val failing = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))) {
        override protected[engine] def rowsPool: WeightedReadPool = pool
        override def preRead(ds: DataSource, dataSourceRepo: DataSourceRepository): Future[Option[PreRead]] =
          if (ds.name == "d2") Future.failed(new IllegalStateException("boom")) else super.preRead(ds, dataSourceRepo)
      }
      val r = Try(Await.result(new InProcessExecutionBackend(failing, noStepRepo)
        .execute(pipeline, Vector(("d1", dataset("d1")), ("d2", dataset("d2"))), Vector.empty, repoOf(Map("d1" -> obj)), new AssertionSink, new TruncationSink(ClaimBudget.perClaim(2.seconds)),
          retain = Set(RootKey("d1"), RootKey("d2"))), 10.seconds))
      r.isFailure shouldBe true
      pool.inUse shouldBe 0L
    }

    "keep a secondary load's rows held until its unit closes" in {
      val pool = new WeightedReadPool(1000 * KiB)
      val obj  = datasetObject(20)
      val engine = engineOver(pool)
      val hold = engine.newRunHold(ClaimBudget.perClaim(2.seconds))
      val rows = Await.result(engine.secondaryLoader(repoOf(Map("d1" -> obj)), new TruncationSink, PagingSink.discard)(hold)(dataset("d1")), 5.seconds)
      rows should have size 20
      pool.inUse shouldBe exact(obj) // the charge outlives the load: held while the consuming step runs
      hold.close()
      pool.inUse shouldBe 0L
    }
  }
}
