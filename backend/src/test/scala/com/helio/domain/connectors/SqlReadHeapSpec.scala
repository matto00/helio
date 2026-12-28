package com.helio.domain.connectors

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import scala.concurrent.{Await, ExecutionContext}
import java.time.Instant
import scala.concurrent.duration._

/** HEL-1963 design D6 / tasks 1.1 and 5.1: the heap one SQL read holds, per shape, through the driver (row-loop peak) and through the
 *  engine's conversion (full-path peak). Every measurement is gated behind `HELIO_SQL_HEAP_EVIDENCE_PATH` (the report file, appended) so the
 *  default suite never runs a 1.6 GB shape; `HELIO_SQL_HEAP_SHAPES` selects ids (`W1,R2,...`, default all; `B1:3180` / `B2:40` size a boundary
 *  shape), `HELIO_SQL_HEAP_LABEL` names the phase (`BEFORE`/`AFTER`) and `HELIO_SQL_HEAP_TIMING=1` times R1 and R2 at 25,000 rows on loopback
 *  and through a proxy adding 10 ms per server-to-client turn. One measurement JVM at a time, `-J-Xmx3g`, `nice -n 19`. */
class SqlReadHeapSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val evidencePath = sys.env.get("HELIO_SQL_HEAP_EVIDENCE_PATH")
  private val label        = sys.env.getOrElse("HELIO_SQL_HEAP_LABEL", "BEFORE")
  private val selection    = sys.env.get("HELIO_SQL_HEAP_SHAPES").map(_.split(",").map(_.trim).filter(_.nonEmpty).toVector)

  private var pg: EmbeddedPostgres = _
  override def beforeAll(): Unit = if (evidencePath.isDefined) pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = if (pg != null) pg.close()

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def shapesToRun: Vector[SqlReadShapes.Shape] = selection match {
    case None => SqlReadShapes.all
    case Some(ids) => ids.flatMap {
      case b1 if b1.startsWith("B1:") => Some(SqlReadShapes.b1(b1.drop(3).toInt))
      case b1 if b1.startsWith("B1o:") => Some(SqlReadShapes.b1(b1.drop(4).toInt))
      case b2 if b2.startsWith("B2:") => Some(SqlReadShapes.b2(b2.drop(3).toInt))
      case "TIMING" => None
      case mb1 if mb1.startsWith("MB1:") => Some(SqlReadShapes.mariaB1(mb1.drop(4).toInt))
      case id => SqlReadShapes.byName(id)
    }
  }

  private def timeOnce(shape: SqlReadShapes.Shape, port: Int): Double = {
    val t0 = System.nanoTime()
    val r  = Await.result(SqlConnectorDriver.execute(SqlReadMeasure.configFor(port, shape.query), shape.rowCap, isBlocked = SqlReadMeasure.admitLocalhost)(ExecutionContext.global), 10.minutes)
    require(r.isRight, s"$shape did not read: $r")
    (System.nanoTime() - t0) / 1e9
  }

  "The SQL read heap measurement" should {
    "record every shape (gated by HELIO_SQL_HEAP_EVIDENCE_PATH)" in {
      assume(evidencePath.isDefined, "HELIO_SQL_HEAP_EVIDENCE_PATH is not set")
      append(s"== $label ${Instant.now()} (MB = 1,048,576 bytes; full-path = driver read + JsonFlattener.detectMapPaths + PipelineRowJson.jsRowToRow, JSON rows live)")
      shapesToRun.foreach { shape =>
        val mysql = shape.name.startsWith("MB1")
        val port  = if (mysql) sys.env("HELIO_SQL_HEAP_MYSQL_PORT").toInt else pg.getPort
        append(s"[$label${if (mysql) " mysql" else ""}] " + SqlReadMeasure.line(SqlReadMeasure.measure(shape, port, mysql = mysql)))
      }
    }

    "time R1 and R2 at 25,000 rows on loopback and through a 10 ms delaying proxy (gated)" in {
      assume(evidencePath.isDefined && sys.env.get("HELIO_SQL_HEAP_TIMING").contains("1"), "HELIO_SQL_HEAP_TIMING is not 1")
      Seq(SqlReadShapes.R1, SqlReadShapes.R2).foreach { shape =>
        val capped = shape.copy(rowCap = 25000)
        timeOnce(capped, pg.getPort) // warm up
        val loop = (1 to 3).map(_ => timeOnce(capped, pg.getPort))
        val proxy = new DelayingTcpProxy(pg.getPort, 10)
        try {
          val delayed = (1 to 3).map(_ => timeOnce(capped, proxy.port))
          append(f"[$label] timing ${shape.name}: loopback ${loop.map(s => f"$s%.2f").mkString("/")} s, 10 ms proxy ${delayed.map(s => f"$s%.2f").mkString("/")} s, " +
            s"server-to-client turns over the 3 proxied reads ${proxy.turns}")
        } finally proxy.close()
      }
    }
  }
}
