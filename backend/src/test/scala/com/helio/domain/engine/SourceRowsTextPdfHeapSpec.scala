package com.helio.domain.engine

import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.domain.engine.SourceRowsShapes._
import com.helio.domain.model.{DataSourceId, PdfSource, PdfSourceConfig, UserId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testsupport.PdfFixtures
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.time.Instant
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._

/** HEL-1987 evaluation-1 item 3 / D12.3: how text and PDF loads map onto the three-term estimator, MEASURED on real files. Gated by
 *  `HELIO_ROWS_HEAP_EVIDENCE_PATH`. Per file: bytes, the estimate before the load (`csvClaimBytes(1, cells, bytes)`), the estimate after the PDF true-up,
 *  the heap of the kept rows alone, and the peak with the bytes still referenced (the in-claim window), MB = 1,048,576 after a double GC. */
class SourceRowsTextPdfHeapSpec extends AnyWordSpec with Matchers {

  private val evidencePath = sys.env.get("HELIO_ROWS_HEAP_EVIDENCE_PATH")
  private val engine       = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))

  private def append(text: String): Unit =
    Files.write(Paths.get(evidencePath.get), (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)

  private def loadText(bytes: Array[Byte], base: Long): (Seq[Row], Double) = {
    val rows = engine.loadTextRowFromBytes("t.txt", bytes)
    (rows, (usedAfterGc() - base) / Mb)
  }

  private def measureText(name: String, make: () => Array[Byte]): Unit = {
    val base  = usedAfterGc()
    val bytes = make()
    val (rows, peakMb) = loadText(bytes, base)
    val peak = peakMb
    require(bytes.nonEmpty)
    val est  = SourceReadLimits.csvClaimBytes(1L, 3L, bytes.length.toLong) / Mb
    val keptMb = { val u = usedAfterGc(); require(rows.nonEmpty); (u - base) / Mb } // bytes dead after this point in the JIT-less frame is not guaranteed: see peak
    append(f"TEXT $name%-34s bytes ${bytes.length / Mb}%7.2f MiB estimate $est%7.2f MB peak(bytes+row) $peak%7.2f MB keptSample $keptMb%7.2f MB est/peak ${est / peak}%.2f")
  }

  private def pdfSource = PdfSource(DataSourceId("p"), "pdf", UserId("u"), Instant.EPOCH, Instant.EPOCH, PdfSourceConfig("x.pdf", None))

  private def measurePdf(name: String, pages: Int, textOf: Int => String): Unit = {
    val base  = usedAfterGc()
    val bytes = PdfFixtures.multiPagePdf((0 until pages).map(textOf))
    val bytesMb = bytes.length / Mb
    val rows  = Await.result(engine.loadPdfRowsFromBytes(pdfSource, bytes), 5.minutes)
    val peak  = (usedAfterGc() - base) / Mb
    val chars = rows.map(r => r("characterCount").asInstanceOf[Int].toLong).sum
    val pre   = SourceReadLimits.csvClaimBytes(1L, 6L, bytes.length.toLong) / Mb
    val post  = (SourceReadLimits.csvClaimBytes(rows.size.toLong, rows.size * 6L, 0L) + 2L * chars) / Mb
    require(bytes.nonEmpty && rows.nonEmpty)
    append(f"PDF  $name%-34s pages $pages%4d bytes $bytesMb%7.2f MiB chars $chars%9d estimateBeforeLoad $pre%7.2f MB estimateAfterTrueUp $post%7.2f MB peak(bytes+rows) $peak%7.2f MB post/peak ${post / peak}%.2f pre/peak ${pre / peak}%.2f")
  }

  "Text and PDF kept heap" should {
    "be measured on real files (gated)" in {
      assume(evidencePath.isDefined, "HELIO_ROWS_HEAP_EVIDENCE_PATH is not set")
      append(s"== text and PDF ${Instant.now()}")
      measureText("1 MiB ASCII", () => ("abcdefghij" * 104858).getBytes(StandardCharsets.UTF_8))
      measureText("15 MiB ASCII (CSV cap size)", () => ("abcdefghij" * 1572864).getBytes(StandardCharsets.UTF_8))
      measureText("5 MiB Latin-1 (e-acute, 2 B UTF-8)", () => ("é" * 2621440).getBytes(StandardCharsets.UTF_8))
      measureText("15 MiB CJK (3 B UTF-8, UTF-16 heap)", () => ("漢" * 5242880).getBytes(StandardCharsets.UTF_8))
      measurePdf("realistic 40 pages x 2 KB", 40, i => ("Quarterly report page " + i + " ") * 80)
      measurePdf("400 pages x 4 KB", 400, i => ("Lorem ipsum dolor sit amet " + i + " ") * 150)
      measurePdf("compressible 100 pages x 20 KB", 100, i => ("x" * 20000))
    }
  }
}
