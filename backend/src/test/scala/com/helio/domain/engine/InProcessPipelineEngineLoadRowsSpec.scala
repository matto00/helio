package com.helio.domain.engine

import com.helio.domain.model.{CsvSourceConfig, ImageSourceConfig, PdfSourceConfig, TextSourceConfig}
import com.helio.domain.model.{CsvSource, ImageSource, PdfSource, TextSource, UserId}
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.steps._
import com.helio.domain.model.DataSourceId
import com.helio.testsupport.PdfFixtures
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import com.helio.testkit.TempDirectorySupport
import spray.json._

import java.nio.charset.StandardCharsets
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** loadRows over URL-backed CSV, text, pdf and image sources (split out of InProcessPipelineEngineSpec). */
class InProcessPipelineEngineLoadRowsSpec extends AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport with InProcessPipelineEngineSpecSupport {

  "InProcessPipelineEngine" should {

    // HEL-862 (design.md Decision 3/4, task 6): the engine-level csvUrlFetch
    // seam — the load-bearing branch for AC3, since a scheduled run never
    // calls DataSourceService.refreshCsv.
    "loadRows: a URL-backed CSV source re-fetches via the seam and reflects CHANGED upstream content across two runs" in {
      var callCount = 0
      val responses = Vector("name,age\nalice,30", "name,age\nalice,31\nbob,40")
      val seamEngine = new InProcessPipelineEngine(
        fileSystem,
        urlFetch = (_: String, _: String) => {
          val body = responses(math.min(callCount, responses.size - 1))
          callCount += 1
          Future.successful(Right(body.getBytes(StandardCharsets.UTF_8)))
        }
      )
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-url"),
        name      = "url-csv-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig("csv/ds-csv-url.csv", sourceUrl = Some("https://example.com/data.csv"))
      )
      val firstRun  = Await.result(seamEngine.loadRows(ds, null), 5.seconds)
      val secondRun = Await.result(seamEngine.loadRows(ds, null), 5.seconds)

      firstRun should have size 1
      firstRun.head("age") shouldBe "30"

      secondRun should have size 2
      secondRun.head("age") shouldBe "31"
      secondRun(1)("name")  shouldBe "bob"
      callCount shouldBe 2
    }

    "loadRows: a snapshot-backed (no sourceUrl) CSV source reads the file and never calls the seam" in {
      val tmp = newTempFile("helio-csv-snapshot-", ".csv").toFile
      val writer = new java.io.PrintWriter(tmp)
      try { writer.println("name,age"); writer.println("carol,50") } finally writer.close()

      var seamCalled = false
      val seamEngine = new InProcessPipelineEngine(
        fileSystem,
        urlFetch = (_: String, _: String) => { seamCalled = true; Future.successful(Right(Array.emptyByteArray)) }
      )
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-snapshot"),
        name      = "snapshot-csv-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig(tmp.getAbsolutePath, sourceUrl = None)
      )
      val rows = Await.result(seamEngine.loadRows(ds, null), 5.seconds)
      rows should have size 1
      rows.head("name") shouldBe "carol"
      seamCalled shouldBe false
    }

    "loadRows: a URL-backed CSV source fails the run with a message naming the source and the reason, on a failing fetch" in {
      val seamEngine = new InProcessPipelineEngine(
        fileSystem,
        urlFetch = (_: String, _: String) => Future.successful(Left("URL host 'sneaky.example' resolves to a disallowed address"))
      )
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-fail"),
        name      = "failing-url-csv",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig("csv/ds-csv-fail.csv", sourceUrl = Some("https://sneaky.example/data.csv"))
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(seamEngine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("failing-url-csv")
      ex.getMessage should include ("disallowed address")
    }

    "loadRows: constructing the engine with the DEFAULT (unconfigured) seam does not throw, and a URL-backed CSV run fails 'not configured'" in {
      noException should be thrownBy new InProcessPipelineEngine(fileSystem)
      val defaultEngine = new InProcessPipelineEngine(fileSystem)
      val ds = CsvSource(
        id        = DataSourceId("ds-csv-unconfigured"),
        name      = "unconfigured-url-csv",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = CsvSourceConfig("csv/ds-csv-unconfigured.csv", sourceUrl = Some("https://example.com/data.csv"))
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(defaultEngine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("not configured")
    }

    // HEL-215: text/Markdown connector — single-row loader.

    "loadRows: TextSource yields exactly one row with content/filename/sizeBytes keys" in {
      val tmp = newTempFile("helio-text-regression-", ".txt").toFile
      val writer = new java.io.PrintWriter(tmp)
      try writer.print("hello world") finally writer.close()

      val ds = TextSource(
        id        = DataSourceId("ds-text-1"),
        name      = "text-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = TextSourceConfig(tmp.getAbsolutePath, sourceUrl = None)
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)
      rows should have size 1
      rows.head("content")   shouldBe "hello world"
      rows.head("filename")  shouldBe tmp.getName
      rows.head("sizeBytes") shouldBe "hello world".getBytes(StandardCharsets.UTF_8).length.toLong
    }

    "loadRows: TextSource with no path config raises a diagnostic error" in {
      val ds = TextSource(
        id        = DataSourceId("ds-text-bad"),
        name      = "broken-text",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = TextSourceConfig("", sourceUrl = None)
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("broken-text")
      ex.getMessage should include ("path")
    }

    // HEL-214: PDF connector — multi-row loader (one row per page), the
    // first content connector whose loadRows case produces more than one row.
    // ─────────────────────────────────────────────────────────────────────────

    "loadRows: PdfSource yields one row per page with correct pageNumber/pageCount/content/characterCount" in {
      val bytes = PdfFixtures.multiPagePdf(Seq("Alpha content", "Beta content", "Gamma content"))
      val tmp   = newTempFile("helio-pdf-regression-", ".pdf").toFile
      java.nio.file.Files.write(tmp.toPath, bytes)

      val ds = PdfSource(
        id        = DataSourceId("ds-pdf-1"),
        name      = "pdf-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = PdfSourceConfig(tmp.getAbsolutePath, sourceUrl = None)
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)

      rows should have size 3
      rows.map(_("pageNumber")) shouldBe Seq(1, 2, 3)
      rows.foreach(_("pageCount") shouldBe 3)
      rows.foreach(r => r("filename") shouldBe tmp.getName)
      rows.foreach(r => r("sizeBytes") shouldBe bytes.length.toLong)

      val contents = rows.map(_("content").asInstanceOf[String])
      contents(0) should include ("Alpha content")
      contents(1) should include ("Beta content")
      contents(2) should include ("Gamma content")

      rows.foreach { r =>
        r("characterCount") shouldBe r("content").asInstanceOf[String].length
      }
    }

    "loadRows: PdfSource with no path config raises a diagnostic error" in {
      val ds = PdfSource(
        id        = DataSourceId("ds-pdf-bad"),
        name      = "broken-pdf",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = PdfSourceConfig("", sourceUrl = None)
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("broken-pdf")
      ex.getMessage should include ("path")
    }

    // HEL-216: image connector — single-row loader with a nested `content`
    // binary-ref map.

    "loadRows: ImageSource yields exactly one row with content/filename/sizeBytes/mimeType/width/height keys" in {
      val tmp = newTempFile("helio-image-regression-", ".png").toFile
      val image = new java.awt.image.BufferedImage(5, 4, java.awt.image.BufferedImage.TYPE_INT_RGB)
      javax.imageio.ImageIO.write(image, "png", tmp)
      val bytes = java.nio.file.Files.readAllBytes(tmp.toPath)

      val ds = ImageSource(
        id        = DataSourceId("ds-image-1"),
        name      = "image-src",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = ImageSourceConfig(tmp.getAbsolutePath, sourceUrl = None)
      )
      val rows = Await.result(engine.loadRows(ds, null), 5.seconds)
      rows should have size 1
      val row = rows.head
      row("filename")  shouldBe tmp.getName
      row("sizeBytes") shouldBe bytes.length.toLong
      row("mimeType")  shouldBe "image/png"
      row("width")     shouldBe 5
      row("height")    shouldBe 4

      val content = row("content").asInstanceOf[Map[String, Any]]
      content("storageKey") shouldBe tmp.getAbsolutePath
      content("mimeType")   shouldBe "image/png"
      content("filename")   shouldBe tmp.getName
      content("sizeBytes")  shouldBe bytes.length.toLong
    }

    "loadRows: ImageSource with no path config raises a diagnostic error" in {
      val ds = ImageSource(
        id        = DataSourceId("ds-image-bad"),
        name      = "broken-image",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = ImageSourceConfig("", sourceUrl = None)
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("broken-image")
      ex.getMessage should include ("path")
    }

    "loadRows: ImageSource with corrupt bytes raises a diagnostic error (not a raw exception)" in {
      val tmp = newTempFile("helio-image-corrupt-", ".png").toFile
      val writer = new java.io.FileOutputStream(tmp)
      try writer.write(Array[Byte](0x00, 0x01, 0x02)) finally writer.close()

      val ds = ImageSource(
        id        = DataSourceId("ds-image-corrupt"),
        name      = "corrupt-image",
        ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        config    = ImageSourceConfig(tmp.getAbsolutePath, sourceUrl = None)
      )
      val ex = intercept[IllegalArgumentException](
        Await.result(engine.loadRows(ds, null), 5.seconds)
      )
      ex.getMessage should include ("Unable to read image dimensions")
    }
  }
}
