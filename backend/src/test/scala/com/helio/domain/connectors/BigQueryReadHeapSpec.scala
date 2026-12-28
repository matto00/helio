package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import scala.collection.mutable.ArrayBuffer

/** HEL-2211: the retained heap of the rows one BigQuery read keeps, measured per shape against `BigQueryRowEstimate`, plus the held schema and the
 *  peak while one large nested cell is rendered as JSON text. The raw page is dropped before the reading, as it is when a read ends its page.
 *  HEL-2218: the shapes live in `BigQueryMeasuredShapes` (fixtures frozen), every reading is printed in exact bytes, and the live check is the
 *  1.10x margin of `BigQueryRowEstimate.HeapMargin`. The run's output is the evidence kept in `measurements.md`; the CI guard is
 *  `BigQueryRowEstimateMarginSpec`, which needs no `HELIO_MEASURE`. */
class BigQueryReadHeapSpec extends AnyWordSpec with Matchers {

  private val memory = ManagementFactory.getMemoryMXBean
  private def usedAfterGc(): Long =
    if (!measuring) 0L else { System.gc(); Thread.sleep(40); System.gc(); memory.getHeapMemoryUsage.getUsed }
  private val Mb = 1048576.0
  // Heap-dependent assertions run only as an opt-in measurement (HELIO_MEASURE=1), as in `DefaultReadHeapSpec`, so a slow CI runner cannot block a
  // merge. Without the flag the shapes are still built and reported, with no forced GC, sampler or reading (every retained figure is 0).
  private val measuring = sys.env.get("HELIO_MEASURE").contains("1")
  private val Margin    = 1.10

  private def f(name: String, tpe: String, mode: String = "NULLABLE", sub: Vector[BqField] = Vector.empty) = BqField(name, tpe, mode, sub)
  private def cell(v: JsValue): JsValue = JsObject("v" -> v)
  private def rowOf(cells: JsValue*): JsValue = JsObject("f" -> JsArray(cells.map(cell).toVector))
  private def str(s: String): JsValue = JsString(s)

  private val subNames = Vector("first_name_of_item", "second_name_of_item", "third_name_of_item")
  private val record   = f("items", "RECORD", "REPEATED", subNames.map(f(_, "STRING")))

  private val report = ArrayBuffer.empty[String]

  "the row estimate" should {
    for (shape <- BigQueryMeasuredShapes.all) {
      s"be at least 1.10 times the retained heap of the built rows: ${shape.name}" in {
        val base = usedAfterGc()
        var raw: Vector[JsValue] = shape.rows
        val estimate = BigQueryRowEstimate.schemaBytes(shape.fields) + raw.iterator.map(BigQueryRowEstimate.rowBytes(shape.fields, _)).sum
        val built    = raw.map(BigQueryTypes.row(shape.fields, _): JsValue)
        raw = null
        val retained = usedAfterGc() - base
        val restEstimate = RestRowEstimate.bytes(built)
        val line = f"${shape.name}%-52s estimate ${estimate / Mb}%9.2f MB  RestRowEstimate ${restEstimate / Mb}%9.2f MB  retained ${retained / Mb}%9.2f MB  ratio ${estimate.toDouble / retained}%6.4f  BYTES key=${shape.key} rows=${shape.count} estimate=$estimate retained=$retained"
        report += line; println(s"MEASURED $line")
        built.size should be > 0
        if (measuring) estimate.toDouble / retained should be >= Margin
      }
    }

    "carry the long-text fixture's real size: 9 rows of 200000 and 31 of 300000 characters" in {
      val long  = BigQueryMeasuredShapes.all.find(_.key == "long text").get
      val chars = long.rawRows.map(_.asJsObject.fields("f").asInstanceOf[JsArray].elements.head.asJsObject.fields("v").asInstanceOf[JsString].value.length.toLong).toVector
      println(s"MEASURED long text characters: total ${chars.sum}, rows of 200000: ${chars.count(_ == 200000)}, rows of 300000: ${chars.count(_ == 300000)}")
      chars.sum shouldBe 11100000L
    }
  }

  "the schema estimate" should {
    "be at least the retained heap of a parsed schema: many short-named fields, and nested single-field records" in {
      val manyJson = JsObject("fields" -> JsArray((1 to 10000).map(i => JsObject("name" -> JsString(s"c$i"), "type" -> JsString("STRING"), "mode" -> JsString("NULLABLE"))).toVector))
      def nest(d: Int): JsValue = JsObject("name" -> JsString(s"n$d"), "type" -> JsString("RECORD"), "mode" -> JsString("NULLABLE"), "fields" -> JsArray(if (d == 0) Vector.empty else Vector(nest(d - 1))))
      val deepJson = JsObject("fields" -> JsArray(Vector(nest(300))))
      def depth(fields: Vector[BqField]): Int = fields.map(f => 1 + depth(f.fields)).maxOption.getOrElse(0)
      // (top-level fields, levels) each wire schema must parse to.
      for ((name, json, expected) <- Seq(("10000 short-named fields", manyJson, (10000, 1)), ("300 nested single-field records", deepJson, (1, 301)))) {
        val base   = usedAfterGc()
        val fields = BigQueryTypes.parseSchema(json)
        val retained = usedAfterGc() - base // the wire JSON `json` stays live, so only the parsed fields are counted
        val estimate = BigQueryRowEstimate.schemaBytes(fields)
        val line = f"schema $name%-40s estimate ${estimate / Mb}%9.3f MB  retained ${retained / Mb}%9.3f MB  ratio ${estimate.toDouble / retained}%6.2f"
        report += line; println(s"MEASURED $line")
        (fields.size, depth(fields)) shouldBe expected
        if (measuring) estimate.toDouble / retained should be >= 1.0
      }
    }
  }

  "rendering one large nested cell" should {
    "peak at a measured multiple of its estimate, reported for the record" in {
      val fields = Vector(record)
      val cells  = (1 to 20000).map(e => cell(JsObject("f" -> JsArray(subNames.indices.map(s => cell(str(s"r-$e-$s"))).toVector)))).toVector
      val raw    = rowOf(JsArray(cells))
      val base   = usedAfterGc()
      val peak   = new AtomicLong(0L)
      val done   = new AtomicBoolean(false)
      val sampler = new Thread(() => while (!done.get) { peak.accumulateAndGet(usedAfterGc(), math.max(_, _)); Thread.sleep(5) })
      sampler.setDaemon(true); if (measuring) sampler.start()
      val built = (1 to 5).map(_ => BigQueryTypes.row(fields, raw)).last
      done.set(true); sampler.join()
      val estimate = BigQueryRowEstimate.rowBytes(fields, raw)
      val line     = f"one nested cell of 20000 elements: estimate ${estimate / Mb}%8.2f MB  peak during rendering above baseline ${(peak.get - base) / Mb}%8.2f MB  (raw cell stays live: ${RestRowEstimate.bytes(Seq(raw)) / Mb}%.2f MB by the REST walk)"
      report += line; println(s"MEASURED $line")
      built.fields should have size 1
    }
  }
}
