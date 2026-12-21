package com.helio.domain.engine

import com.helio.domain.connectors.{ClaimBudget, RowsHold, WeightedReadPool}
import com.helio.domain.model.{DataSourceId, DatasetSource, UserId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.CsvLimits
import com.helio.services.sources.formats.{ObjectFormat, ObjectFormatLimits, ObjectFormatParser}
import com.helio.testsupport.{CsvLoadSupport, SameHashNames}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.DurationInt
import scala.util.Try

/** HEL-2212 D5: a CSV header and a dataset's columns are checked for names that share a hash code before the first row, on every path that reads them. Small
 *  inputs, no clock. Eight clashing names, and nine that clash in neither the raw nor the trimmed form, are guards. */
class CsvDatasetSameHashSpec extends AnyWordSpec with Matchers with CsvLoadSupport {

  import SameHashNames._

  private val Refusal = SourceReadLimits.HeaderSameHashMessage

  private def csvOf(header: Seq[String]): String = header.mkString(",") + "\n" + header.map(_ => "1").mkString(",") + "\n"
  private def bytes(s: String): Array[Byte]      = s.getBytes(StandardCharsets.UTF_8)

  /** Nine names that share a hash code only once their leading spaces are removed (each has its own number of spaces, so the raw hash codes differ). */
  private def paddedOnly: Vector[String] = sameHash(9).zipWithIndex.map { case (n, i) => (" " * (i + 1)) + n }

  "CsvLimits.violation" should {
    "refuse a header of nine names that share a hash code, with the header message and no name" in {
      val v = CsvLimits.violation(bytes(csvOf(sameHash(9))))
      v shouldBe Some(Refusal)
      sameHash(9).foreach(n => v.get should not include n)
    }

    "refuse nine names that share a hash code only when trimmed (inference trims, the run loader does not)" in {
      paddedOnly.map(_.hashCode).distinct.size should be > 8
      CsvLimits.violation(bytes(csvOf(paddedOnly))) shouldBe Some(Refusal)
    }

    "refuse them when the file has no data row" in {
      CsvLimits.violation(bytes(sameHash(9).mkString(",") + "\n")) shouldBe Some(Refusal)
    }

    "keep the size message for a file over a size limit (guard)" in {
      CsvLimits.violation(bytes("a\n" + "1\n" * (CsvLimits.maxRows.toInt + 1))) shouldBe Some(CsvLimits.message)
    }

    "accept eight names that share a hash code, and many ordinary names (guard)" in {
      CsvLimits.violation(bytes(csvOf(sameHash(8)))) shouldBe None
      CsvLimits.violation(bytes(csvOf(plain(3000)))) shouldBe None
    }
  }

  "A pipeline run over a CSV source" should {
    "fail with a read-limit exception naming the source when the header clashes" in {
      val e = Try(loadCsv(csvOf(sameHash(9)))).failed.get
      e shouldBe a[SourceReadLimitException]
      e.getMessage should (include("csv-load") and include(Refusal))
      sameHash(9).foreach(n => e.getMessage should not include n)
    }

    "read eight clashing names as before (guard)" in {
      loadCsv(csvOf(sameHash(8))).head.keySet shouldBe sameHash(8).toSet
    }
  }

  "The object-format CSV parser" should {
    "refuse the same header" in {
      val r = ObjectFormatParser.parse(bytes(csvOf(sameHash(9))), ObjectFormat.Csv, ObjectFormatLimits.Caps.Default)
      r shouldBe Left(Refusal)
    }
    "read eight clashing names (guard)" in {
      ObjectFormatParser.parse(bytes(csvOf(sameHash(8))), ObjectFormat.Csv, ObjectFormatLimits.Caps.Default).map(_.size) shouldBe Right(1)
    }
  }

  "A pipeline run over a dataset source" should {
    implicit val ec: ExecutionContext = ExecutionContext.global
    val engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))
    val pool   = new WeightedReadPool(512L * 1024L * 1024L)
    val source = DatasetSource(DataSourceId("ds-dataset-hash"), "dataset-hash", UserId("00000000-0000-0000-0000-000000000001"), Instant.now(), Instant.now())

    def datasetOf(columns: Seq[String]): JsObject = JsObject(
      "columns" -> JsArray(columns.map(c => JsObject("name" -> JsString(c), "type" -> JsString("string")): JsValue).toVector),
      "rows"    -> JsArray(JsArray(columns.map(_ => JsString("v"): JsValue).toVector))
    )

    def load(columns: Seq[String]): Try[Seq[Map[String, Any]]] = {
      val hold = new RowsHold(pool, ClaimBudget.request())
      try Try(Await.result(engine.loadPreRead(source, PreRead.DatasetRows(Some(datasetOf(columns))), hold), 1.minute)._1)
      finally hold.close()
    }

    "fail with a read-limit exception naming the source when the columns clash" in {
      val e = load(sameHash(9)).failed.get
      e shouldBe a[SourceReadLimitException]
      e.getMessage should (include("dataset-hash") and include(Refusal))
      sameHash(9).foreach(n => e.getMessage should not include n)
    }

    "read eight clashing columns as before (guard)" in {
      load(sameHash(8)).get.head.keySet shouldBe sameHash(8).toSet
    }
  }
}
