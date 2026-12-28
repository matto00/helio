package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, DelayingTcpProxy, RestRowEstimate, RowsHold, SourceRowsPool, SqlConnectorDriver, SqlReadMeasure, SqlReadShapes, WeightedReadPool}
import com.helio.domain.engine.SourceRowsShapes._
import com.helio.domain.model.{CsvSource, CsvSourceConfig, DataSourceId, UserId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsObject

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

/** HEL-1987 task 5.1: the AFTER counterpart of `SourceRowsConcurrentHeapSpec`: the same four concurrent workers, now through the rows pool, each as
 *  its own unit that closes when its read ends (a run's walk takes the rows over; the walk is the stated unbounded residual). Every worker's own
 *  outcome (completed, busy, `OutOfMemoryError`) and wait is recorded; the peak is the heap during the reads and the peak pool-accounted bytes.
 *  Gated by `HELIO_ROWS_HEAP_EVIDENCE_PATH` + `HELIO_ROWS_HEAP_SCENARIO` (`sql4`, `mixed`, `rest4`, `sqlsmall4`); `HELIO_ROWS_HEAP_POOL_MB` injects a
 *  pool of that size (the scaled proof), else the shared 352 MB pool. */
class SourceRowsAfterHeapSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val evidencePath = sys.env.get("HELIO_ROWS_HEAP_EVIDENCE_PATH")
  private val scenario     = sys.env.get("HELIO_ROWS_HEAP_SCENARIO")
  private val label        = sys.env.getOrElse("HELIO_ROWS_HEAP_LABEL", "AFTER")
  private val poolMb       = sys.env.get("HELIO_ROWS_HEAP_POOL_MB").map(_.toLong)
  private val enabled      = evidencePath.isDefined && scenario.isDefined

  private var pg: EmbeddedPostgres = _
  override def beforeAll(): Unit = if (enabled) pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = if (pg != null) pg.close()

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private implicit val globalEc: ExecutionContext = ExecutionContext.global
  private val threadEc: ExecutionContext = new ExecutionContext {
    def execute(r: Runnable): Unit = { val t = new Thread(r, "rows-measure"); t.setDaemon(true); t.start() }
    def reportFailure(t: Throwable): Unit = ()
  }

  private val pool: WeightedReadPool = poolMb.fold(SourceRowsPool.shared)(mb => new WeightedReadPool(mb * 1048576L, SourceReadLimits.SourceRowsFairnessMillis))
  private val csvEngine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))) {
    override protected[engine] def rowsPool: WeightedReadPool = pool
  }

  private def newHold() = new RowsHold(pool, ClaimBudget.request())

  /** Scenarios `h` and `hslow` read a default-cap shape through a delaying proxy (10 ms / 2,000 ms a server-to-client turn): the slow upstream. */
  private lazy val proxy = new DelayingTcpProxy(pg.getPort, if (scenario.contains("hslow")) 2000 else 10)

  private def sql(shape: SqlReadShapes.Shape): () => Int = () => {
    val h = newHold()
    try {
      val port = if (scenario.exists(_.startsWith("h"))) proxy.port else pg.getPort
      val r = Await.result(SqlConnectorDriver.execute(SqlReadMeasure.configFor(port, shape.query), shape.rowCap, isBlocked = SqlReadMeasure.admitLocalhost, rows = h)(threadEc), 10.minutes)
      val rows = r.fold(m => throw new IllegalStateException(m), identity)
      val js   = rows.map(JsObject(_)).toVector
      toEngineRows(js).size
    } finally h.close()
  }

  /** The REST driver's accounting on a parsed page (no server here): claim, parse, charge, convert. */
  private def rest(rows: Int): () => Int = () => {
    val h = newHold()
    try {
      if (!Await.result(h.claimIfEmpty(SourceReadLimits.restClaimBytes(rows)), 30.seconds)) throw new IllegalStateException(SourceReadLimits.SourceRowsBusyMessage)
      val acct = h.open(SourceReadLimits.restClaimBytes(rows))
      val js   = restRead(RestShape("R3 wide", rows, rows, wideRow))
      if (!acct.charge(RestRowEstimate.bytes(js))) throw new IllegalStateException(SourceReadLimits.SourceRowsBusyMessage)
      val n = toEngineRows(js).size
      acct.settle(); n
    } finally h.close()
  }

  private def csv(): () => Int = () => {
    val src   = CsvSource(DataSourceId("c"), "csv", UserId("u"), Instant.EPOCH, Instant.EPOCH, CsvSourceConfig("x.csv"))
    val h     = newHold()
    try Await.result(csvEngine.loadPreRead(src, PreRead.Bytes(csvBytes(15000, 20, 50)), h), 5.minutes)._1.size finally h.close()
  }

  private def workersFor(s: String): Vector[(String, () => Int)] = s match {
    case "sql4"      => Vector.fill(4)("B2 sql 25000x28" -> sql(SqlReadShapes.b2(28)))
    case "sqlsmall4" => Vector.fill(4)("B2 sql 8000x28" -> sql(SqlReadShapes.b2(28, rows = 8000)))
    case "mixed"     => Vector("B2 sql 25000x28" -> sql(SqlReadShapes.b2(28)), "B2 sql 25000x28" -> sql(SqlReadShapes.b2(28)), "REST R3 25000" -> rest(25000), "CSV 14.6 MiB" -> csv())
    case "rest4"     => Vector.fill(4)("REST R3 25000" -> rest(25000))
    case "h" | "hslow" => Vector.fill(4)("R4 sql 1000x30 default cap" -> sql(SqlReadShapes.R4))
    case other       => throw new IllegalArgumentException(other)
  }

  "The worst concurrent source-read case through the rows pool" should {
    "record each worker's outcome and the peak heap and pool bytes (gated)" in {
      assume(enabled, "HELIO_ROWS_HEAP_EVIDENCE_PATH or HELIO_ROWS_HEAP_SCENARIO is not set")
      val xmx     = Runtime.getRuntime.maxMemory() / Mb
      val ws      = workersFor(scenario.get)
      val before  = usedAfterGc()
      val samples = ArrayBuffer.empty[Long]
      val poolPeak = new AtomicReference[Long](0L)
      @volatile var running = true
      val sampler = new Thread(() => while (running) {
        val u = try usedAfterGc() catch { case _: Throwable => 0L }
        samples.synchronized(samples += u)
        poolPeak.accumulateAndGet(pool.inUse, (a, b) => math.max(a, b)); Thread.sleep(50)
      }, "rows-sampler")
      sampler.setDaemon(true); sampler.start()
      val outcomes = new Array[String](ws.size)
      val waits    = new Array[Double](ws.size)
      val done     = new CountDownLatch(ws.size)
      val t0       = System.nanoTime()
      ws.zipWithIndex.foreach { case ((_, work), i) =>
        val t = new Thread(() => {
          val s = System.nanoTime()
          try { val n = work(); outcomes(i) = s"ok($n rows)" }
          catch {
            case e: OutOfMemoryError => outcomes(i) = "OutOfMemoryError"
            case e: Throwable        => outcomes(i) = (if (e.getMessage != null && e.getMessage.contains("busy")) "BUSY " else "ERROR ") + e.getClass.getSimpleName + ": " + String.valueOf(e.getMessage).take(60)
          } finally { waits(i) = (System.nanoTime() - s) / 1e9; poolPeak.accumulateAndGet(pool.inUse, (a, b) => math.max(a, b)); done.countDown() }
        }, s"worker-$i")
        t.setDaemon(true); t.start()
      }
      done.await()
      val seconds = (System.nanoTime() - t0) / 1e9
      running = false; sampler.join()
      val peak = (samples.synchronized(samples.max) - before) / Mb
      append(f"[$label] scenario ${scenario.get}%-9s pool ${pool.capacity / Mb}%.0f MB maxHeap $xmx%.0f MB peakHeap $peak%.1f MB peakPoolInUse ${poolPeak.get / Mb}%.1f MB total $seconds%.1f s; workers: " +
        ws.indices.map(i => s"${ws(i)._1} -> ${outcomes(i)} in ${f"${waits(i)}%.1f"} s").mkString(" | ") + f"; poolInUseAtEnd ${pool.inUse / Mb}%.1f MB")
    }
  }
}
