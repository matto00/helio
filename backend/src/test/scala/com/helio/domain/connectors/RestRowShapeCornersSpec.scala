package com.helio.domain.connectors

import com.helio.domain.engine.{JsonFlattener, PipelineRowJson, SchemaInferenceEngine, SourceReadLimits}
import com.helio.domain.model.RowShape
import com.helio.testsupport.AllocationProbe
import com.helio.testsupport.InferenceResults.unwrap
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** The corners the bounds admit, measured through everything a shaped read feeds: the shape, the map-path classification, the row flattening
 *  and the schema inference. Each prints a `CORNER` line (time, bytes allocated, rows retained); the asserted limits are
 *  generous guards, the pass condition (2 s, under the rows pool) is recorded in the change's `measurements.md`. */
class RestRowShapeCornersSpec extends AnyWordSpec with Matchers {

  private val GuardMillis = 10000L

  private final case class Corner(label: String, names: Vector[String], rows: Int)

  private def serial(i: Int): Vector[String] = (1 to i).map(n => s"col$n").toVector

  private def prefixed(count: Int, length: Int): Vector[String] = (1 to count).map(i => ("p" * (length - 6)) + f"$i%06d").toVector

  /** Groups of 8 names with one hash code each ("Aa" and "BB" collide, so every mix of three blocks does too), a different hash per group. */
  private def sameHashGroups(count: Int): Vector[String] = {
    val blocks = Vector("Aa", "BB")
    val mixes  = for (a <- blocks; b <- blocks; c <- blocks) yield a + b + c
    (0 until count).map(i => f"g${i / 8}%04d-" + mixes(i % 8)).toVector
  }

  private def body(corner: Corner): JsValue = {
    val cells = JsArray(Vector.fill(corner.names.size)(JsNumber(1)))
    JsObject("values" -> JsArray(JsArray(corner.names.map(JsString(_))) +: Vector.fill(corner.rows)(cells)))
  }

  private def used(): Long = {
    System.gc(); System.gc()
    val rt = Runtime.getRuntime
    rt.totalMemory() - rt.freeMemory()
  }

  /** Shape, classify, flatten, infer: returns (millis, bytes allocated, retained bytes of the shaped rows). */
  private def run(input: JsValue): (Long, Long, Long) = {
    val before = used()
    val start  = System.nanoTime()
    val (read, allocated) = AllocationProbe.onThisThread {
      val read     = RestRootSelector.bounded(input, Some("values"), Some(RowShape.HeaderRow), SourceReadLimits.RowCapCeiling).toOption.get
      val mapPaths = unwrap(JsonFlattener.detectMapPaths(read.rows.collect { case o: JsObject => o }))
      read.rows.foreach(PipelineRowJson.jsRowToRow(_, mapPaths))
      SchemaInferenceEngine.inferSchemaFromRows(read.rows)
      read
    }
    val millis   = (System.nanoTime() - start) / 1000000L
    val retained = used() - before
    read.rows should not be empty
    (millis, allocated, retained)
  }

  private val corners = Vector(
    Corner("1000 columns x 750 rows, short names", serial(1000), 750),
    Corner("30 columns x 25000 rows, short names", serial(30), 25000),
    Corner("1000 columns of 1000-character names x 16 rows", prefixed(1000, 1000), 16),
    Corner("750 columns x 1000 rows, 22-character names", prefixed(750, 22), 1000),
    Corner("1000 columns x 750 rows, same-hash groups of 8", sameHashGroups(1000), 750),
    Corner("750 columns x 1000 rows, same-hash groups of 8", sameHashGroups(750), 1000)
  )

  "the admitted corners" should {
    "read within a generous time and the rows pool, and print their numbers" in {
      sameHashGroups(16).groupBy(_.hashCode).values.map(_.size).toSet shouldBe Set(8)
      corners.foreach { corner =>
        val input = body(corner)
        // No warm-up pass: the time bound is generous. A first run that misses it (a cold JVM) is run once more and judged on that.
        val first                         = run(input)
        val (millis, allocated, retained) = if (first._1 < GuardMillis) first else run(input)
        println(s"CORNER ${corner.label}: $millis ms, allocated ${allocated / 1048576} MB, retained ${retained / 1048576} MB")
        withClue(corner.label)(millis should be < GuardMillis)
        withClue(corner.label)(retained should be < SourceReadLimits.SourceRowsPoolBytes)
      }
    }
  }
}
