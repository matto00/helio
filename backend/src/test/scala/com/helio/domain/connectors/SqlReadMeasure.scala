package com.helio.domain.connectors

import com.helio.domain.engine.{JsonFlattener, PipelineRowJson, SourceReadLimits}
import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.InferenceResults._
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.SqlTestTls
import spray.json._

import java.lang.management.ManagementFactory
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.util.{Failure, Success}
import scala.concurrent.{Await, ExecutionContext, TimeoutException}

/** HEL-1963 design D6: measures one shape through `SqlConnectorDriver.execute` (the driver read, the row-loop peak) and then through the
 *  engine's conversion (`JsonFlattener.detectMapPaths` + `PipelineRowJson.jsRowToRow` exactly as `InProcessPipelineEngine` runs them, JSON
 *  rows held live: the full-path peak). Method as `LargeReadHeapSpec`: double GC before, a background after-GC sampler during, MB = 1,048,576. */
object SqlReadMeasure {

  final case class Result(
      shape: String, outcome: String, rows: Int, rowLoopPeakMb: Double, fullPathPeakMb: Double, postMb: Double, seconds: Double,
      digest: String, avgWireBytes: Long, estimateBytes: Long)

  val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private val memory = ManagementFactory.getMemoryMXBean
  def usedAfterGc(): Long = { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }

  /** SHA-256 over every row's keys-sorted compact print, in query order (design D6 identity check). */
  def digestOf(rows: Seq[Map[String, JsValue]]): String = {
    val md = MessageDigest.getInstance("SHA-256")
    rows.foreach { r =>
      val line = r.toSeq.sortBy(_._1).map { case (k, v) => k + ":" + v.compactPrint }.mkString("{", ",", "}\n")
      md.update(line.getBytes("UTF-8"))
    }
    md.digest().map("%02x".format(_)).mkString
  }

  /** The row's wire bytes: encoded value lengths plus pgjdbc's per-column (4) and per-row (7) framing. */
  def wireBytes(row: Map[String, JsValue]): Long =
    row.values.map {
      case JsString(s) => s.getBytes("UTF-8").length.toLong + 4
      case JsNull      => 4L
      case other       => other.compactPrint.length.toLong + 4
    }.sum + 7

  /** The row estimate of design D4, priced from the same limits object the driver reads. */
  def estimateBytes(rows: Seq[Map[String, JsValue]]): Long =
    rows.map { r =>
      SourceReadLimits.sqlRowBytes(r.values.map {
        case JsString(s) => SourceReadLimits.sqlStringBytes(s.length)
        case _: JsNumber => SourceReadLimits.SqlNumberBytes
        case _           => SourceReadLimits.SqlValueOverheadBytes
      }.sum)
    }.sum

  def configFor(port: Int, query: String): SqlSourceConfig = SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", port, "postgres", "postgres", "postgres", query))

  def mysqlConfigFor(port: Int, query: String): SqlSourceConfig = SqlSourceConfig("mysql", "localhost", port, "probe", "probe", "probe", query)

  def measure(shape: SqlReadShapes.Shape, port: Int, rowCap: Option[Int] = None, mysql: Boolean = false): Result = {
    val cfg    = if (mysql) mysqlConfigFor(port, shape.query) else configFor(port, shape.query)
    val before = usedAfterGc()
    @volatile var phase = 0
    val samples = Array(ArrayBuffer.empty[Long], ArrayBuffer.empty[Long])
    @volatile var running = true
    val sampler = new Thread(() => while (running) { val u = usedAfterGc(); samples(phase).synchronized(samples(phase) += u); Thread.sleep(100) }, "sql-heap-sampler")
    sampler.setDaemon(true); sampler.start()
    val oom = new AtomicReference[Throwable]()
    val ec: ExecutionContext = new ExecutionContext {
      def execute(r: Runnable): Unit = { val t = new Thread(() => try r.run() catch { case e: Throwable => oom.set(e) }, "sql-measure"); t.setDaemon(true); t.start() }
      def reportFailure(t: Throwable): Unit = oom.set(t)
    }
    val t0 = System.nanoTime()
    val fut = SqlConnectorDriver.execute(cfg, rowCap.getOrElse(shape.rowCap), isBlocked = admitLocalhost)(ec)
    var outcome = ""
    var rows    = Vector.empty[Map[String, JsValue]]
    val deadline = System.nanoTime() + 20.minutes.toNanos
    try {
      while (!fut.isCompleted && oom.get == null && System.nanoTime() < deadline) try Await.ready(fut, 500.millis) catch { case _: TimeoutException => () }
      if (oom.get != null) outcome = s"ERROR ${oom.get.getClass.getSimpleName}: ${oom.get.getMessage}"
      else if (!fut.isCompleted) outcome = "TIMED OUT after 20 min"
      else fut.value.get match {
        case Success(Right(r)) => rows = r.toVector; outcome = "ADMITTED"
        case Success(Left(m))  => outcome = s"REFUSED: $m"
        case Failure(e)        => outcome = s"FAILED ${e.getClass.getSimpleName}: ${e.getMessage}"
      }
    } finally samples(0).synchronized(samples(0) += usedAfterGc())
    val seconds = (System.nanoTime() - t0) / 1e9
    phase = 1
    var fullPeakHolder: Seq[Any] = Nil
    if (rows.nonEmpty) {
      val mapPaths = JsonFlattener.detectMapPaths(rows.map(JsObject(_)))
      val engineRows = rows.map(r => PipelineRowJson.jsRowToRow(JsObject(r), mapPaths))
      fullPeakHolder = Seq(engineRows, rows)
      samples(1).synchronized(samples(1) += usedAfterGc())
    }
    running = false; sampler.join()
    val loopPeak = (samples(0).max - before) / 1048576.0
    val fullPeak = if (samples(1).isEmpty) loopPeak else (math.max(samples(1).max, samples(0).max) - before) / 1048576.0
    val post     = (usedAfterGc() - before) / 1048576.0
    require(fullPeakHolder != null)
    val avgWire = if (rows.isEmpty) 0L else rows.take(200).map(wireBytes).sum / math.min(200, rows.size)
    Result(shape.name, outcome, rows.size, loopPeak, fullPeak, post, seconds, if (rows.isEmpty) "" else digestOf(rows), avgWire, estimateBytes(rows))
  }

  def line(r: Result): String =
    f"${r.shape}%-36s ${r.outcome.take(100)}%-100s rows ${r.rows}%6d row-loop ${r.rowLoopPeakMb}%8.1f MB full-path ${r.fullPathPeakMb}%8.1f MB " +
      f"post ${r.postMb}%8.1f MB ${r.seconds}%6.2f s avgWire ${r.avgWireBytes}%d est ${r.estimateBytes / 1048576.0}%8.1f MB digest ${r.digest}"
}
