package com.helio.domain.engine

import com.helio.domain.connectors.{SqlConnectorDriver, SqlReadMeasure, SqlReadShapes}
import com.helio.domain.engine.SourceRowsShapes._
import com.helio.testsupport.InferenceResults._
import com.helio.domain.model.{CsvSource, CsvSourceConfig, DataSourceId, UserId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-1987 task 1.3 (and 5.1): the worst concurrent case on main's path, at the machine cap of 4 concurrent reads. Every read runs on its own
 *  thread through the real read path (SQL: `SqlConnectorDriver.execute` + the engine's conversion; REST: parse + `toEngineRows`; CSV: the
 *  engine's loader) and HOLDS its rows until all four have finished (a run's roots are all held until the walk takes them over). A background
 *  after-GC sampler records the peak (method of `SqlReadMeasure`). Gated by `HELIO_ROWS_HEAP_EVIDENCE_PATH`; `HELIO_ROWS_HEAP_SCENARIO` selects
 *  `sql4` (4 x B2), `mixed` (2 x B2 + REST R3 25000 + CSV at the byte cap), `rest4` (4 x R3 25000). Under a reduced `HELIO_TEST_JVM_XMX` the same
 *  scenario is the scaled proof: a worker's `OutOfMemoryError` is the outcome. One measurement JVM at a time. */
class SourceRowsConcurrentHeapSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val evidencePath = sys.env.get("HELIO_ROWS_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_ROWS_HEAP_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_ROWS_HEAP_LABEL", "BEFORE")
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private var pg: EmbeddedPostgres = _
  override def beforeAll(): Unit = if (enabled) pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = if (pg != null) pg.close()

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private val failure = new AtomicReference[Throwable]()
  private val threadEc: ExecutionContext = new ExecutionContext {
    def execute(r: Runnable): Unit = { val t = new Thread(() => try r.run() catch { case e: Throwable => failure.compareAndSet(null, e) }, "rows-measure"); t.setDaemon(true); t.start() }
    def reportFailure(t: Throwable): Unit = failure.compareAndSet(null, t)
  }

  private implicit val globalEc: ExecutionContext = ExecutionContext.global
  private val csvEngine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))

  private def sqlRead(shape: SqlReadShapes.Shape): AnyRef = {
    val r = Await.result(SqlConnectorDriver.execute(SqlReadMeasure.configFor(pg.getPort, shape.query), shape.rowCap, isBlocked = SqlReadMeasure.admitLocalhost)(threadEc), 10.minutes)
    val rows = r.getOrElse(throw new IllegalStateException("read refused: " + r.left.toOption.getOrElse("")))
    val js   = rows.map(JsObject(_)).toVector
    val mapPaths = JsonFlattener.detectMapPaths(js.collect { case o: JsObject => o })
    Seq(js, js.map(PipelineRowJson.jsRowToRow(_, mapPaths)))
  }

  private def restRead25000(): AnyRef = {
    val js = restRead(RestShape("R3 wide 25000", 25000, 25000, wideRow))
    Seq(js, toEngineRows(js))
  }

  private def csvRead(): AnyRef = {
    val src = CsvSource(DataSourceId("c"), "csv", UserId("u"), Instant.EPOCH, Instant.EPOCH, CsvSourceConfig("x.csv"))
    val bytes = csvBytes(15000, 20, 50)
    Seq(bytes, Await.result(csvEngine.csvRowsWithinLimits(src, bytes), 5.minutes)._1)
  }

  private def workersFor(s: String): Vector[(String, () => AnyRef)] = s match {
    case "sql4"  => Vector.fill(4)("B2 sql 25000x28" -> (() => sqlRead(SqlReadShapes.b2(28))))
    case "mixed" => Vector("B2 sql 25000x28" -> (() => sqlRead(SqlReadShapes.b2(28))), "B2 sql 25000x28" -> (() => sqlRead(SqlReadShapes.b2(28))),
                           "REST R3 25000 single" -> (() => restRead25000()), "CSV 15000x20x50 (14.6 MiB)" -> (() => csvRead()))
    case "rest4" => Vector.fill(4)("REST R3 25000 single" -> (() => restRead25000()))
    case other   => throw new IllegalArgumentException(other)
  }

  "The worst concurrent source-read case on main's path" should {
    "record the peak heap of the selected scenario (gated)" in {
      assume(enabled, "HELIO_ROWS_HEAP_EVIDENCE_PATH or HELIO_ROWS_HEAP_SCENARIO is not set")
      val xmx = Runtime.getRuntime.maxMemory() / Mb
      val ws  = workersFor(scenario.get)
      val before = usedAfterGc()
      val samples = ArrayBuffer.empty[Long]
      @volatile var running = true
      val sampler = new Thread(() => while (running) { val u = try usedAfterGc() catch { case _: Throwable => 0L }; samples.synchronized(samples += u); Thread.sleep(100) }, "rows-sampler")
      sampler.setDaemon(true); sampler.start()
      val held  = new Array[AnyRef](ws.size)
      val done  = new CountDownLatch(ws.size)
      val t0    = System.nanoTime()
      ws.zipWithIndex.foreach { case ((_, work), i) =>
        val t = new Thread(() => try { held(i) = work() } catch { case e: Throwable => failure.compareAndSet(null, e) } finally done.countDown(), s"worker-$i")
        t.setDaemon(true); t.start()
      }
      done.await()
      val seconds = (System.nanoTime() - t0) / 1e9
      val allHeld = try usedAfterGc() catch { case _: Throwable => 0L }
      running = false; sampler.join()
      require(held != null)
      val peak = (samples.synchronized(samples.max).max(allHeld) - before) / Mb
      val outcome = Option(failure.get).fold("COMPLETED (no error)")(e => s"ERROR ${e.getClass.getSimpleName}: ${e.getMessage}")
      append(f"[$label] scenario ${scenario.get}%-6s workers ${ws.map(_._1).mkString(" + ")} maxHeap $xmx%.0f MB peak $peak%.1f MB allHeldAfterGc ${(allHeld - before) / Mb}%.1f MB in $seconds%.1f s outcome $outcome")
    }
  }
}
