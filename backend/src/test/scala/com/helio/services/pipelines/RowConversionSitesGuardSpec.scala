package com.helio.services.pipelines

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.File
import scala.io.Source

/** HEL-2234 guard G1 (a guard, not a proof of speed: the CPU probes are): every place that turns an engine row into JSON goes through `PipelineRowJson.rowToJsMap`
 *  (or `transform` for the sample encoder), never `row.map { case (k, v) => k -> ... }`, which rebuilds a hashed map and is quadratic for column names that share a hash code.
 *  Each file below names how many conversions it must hold, so reverting one site makes this fail. */
class RowConversionSitesGuardSpec extends AnyWordSpec with Matchers {

  private val base = if (new File("src/main/scala/com/helio").isDirectory) "src/main/scala/com/helio" else "backend/src/main/scala/com/helio"

  private def text(path: String): String = {
    val src = Source.fromFile(new File(s"$base/$path"), "UTF-8")
    try src.mkString finally src.close()
  }

  private val Rebuild = """\.map\s*\{\s*case\s*\(k,\s*v\)\s*=>\s*k\s*->\s*(PipelineRowJson\.)?(anyToJsValue|encodeValue)\(v\)""".r

  /** (file, conversions through `needle`) */
  private val sites = Seq(
    ("services/pipelines/RunExecutorSuccessOps.scala", "PipelineRowJson.rowToJsMap(", 1),
    ("services/pipelines/RunSucceededWritesChain.scala", "PipelineRowJson.rowToJsMap(", 1),
    ("services/pipelines/PipelineRunPreview.scala", "PipelineRowJson.rowToJsMap(", 2),
    ("services/pipelines/PipelineRunQueries.scala", "PipelineRowJson.rowToJsMap(", 1),
    ("services/pipelines/PipelineRunBackfill.scala", "PipelineRowJson.rowToJsMap(", 1),
    ("services/alerts/HistoryBaseline.scala", "PipelineRowJson.rowToJsMap(", 1),
    ("infrastructure/persistence/sources/DataSourceWriteBackOps.scala", "PipelineRowJson.rowToJsMap(", 1),
    ("services/sources/SampleRowJson.scala", "row.transform(", 1),
    ("domain/engine/PipelineRowJson.scala", ".transform(", 2)
  )

  "the engine-row to JSON conversions" should {
    sites.foreach { case (file, needle, expected) =>
      s"in $file make $expected conversion(s) with `$needle` and rebuild no map" in {
        val source = text(file)
        Rebuild.findFirstIn(source) shouldBe empty
        source.sliding(needle.length).count(_ == needle) shouldBe expected
      }
    }
    "keep JsonTextLength.ofRow free of any row rebuild" in {
      val source = text("domain/engine/JsonTextLength.scala")
      source should not include "row.map"
      source should not include "JsObject(row"
    }
  }
}
