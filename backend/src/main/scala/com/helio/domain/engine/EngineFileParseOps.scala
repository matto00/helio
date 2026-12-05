package com.helio.domain.engine

import com.helio.domain.model.{CsvSource, PdfSource}
import com.helio.services.sources.{CsvLimits, ImageSourceSupport, PdfTextSupport}
import PipelineRowJson.Row
import java.nio.charset.StandardCharsets
import scala.concurrent.Future
import scala.util.{Failure, Success}
import scala.collection.mutable

private[engine] trait EngineFileParseOps { this: InProcessPipelineEngine =>

  // ── Text loader (HEL-215): single-row loader, deliberately not shared with
  // CSV's multi-row loader — HEL-214 (PDF) and HEL-216 (Image, below) each add
  // their own `loadRows` case with its own extraction logic rather than
  // generalizing this over multiple data points. ───────────────────────────

  private[engine] def loadTextRowFromBytes(path: String, bytes: Array[Byte]): Seq[Row] = {
    val content  = new String(bytes, StandardCharsets.UTF_8)
    val filename = java.nio.file.Paths.get(path).getFileName.toString
    Seq(Map("content" -> content, "filename" -> filename, "sizeBytes" -> bytes.length.toLong))
  }

  // ── PDF loader (HEL-214): multi-row loader (one row per page) — the first
  // content connector whose `loadRows` case produces more than one row.
  // Extraction is deferred to this pipeline-run-time call, per the
  // pipeline-only-bindings invariant; ingest time only validates the file is
  // a well-formed, non-encrypted PDF (see `PdfTextSupport.validate`). ───────

  private[engine] def loadPdfRowsFromBytes(source: PdfSource, bytes: Array[Byte]): Future[Seq[Row]] =
    PdfTextSupport.extractPages(bytes) match {
      case Success(pages) =>
        val filename  = java.nio.file.Paths.get(source.config.path).getFileName.toString
        val pageCount = pages.size
        Future.successful(pages.zipWithIndex.map { case (text, idx) =>
          Map(
            "content"        -> text,
            "filename"       -> filename,
            "sizeBytes"      -> bytes.length.toLong,
            "pageNumber"     -> (idx + 1),
            "pageCount"      -> pageCount,
            "characterCount" -> text.length
          )
        })
      case Failure(e) =>
        Future.failed(
          new IllegalArgumentException(
            "PDF data source '" + source.name + "' (id=" + source.id.value +
              ") could not be parsed: " + e.getMessage
          )
        )
    }

  // ── Image loader (HEL-216): own case, deliberately not shared with
  // TextSource's loader, per HEL-215's design note that this dispatch is
  // per-connector rather than generalized. `content` carries the nested
  // `binary-ref` map (`storageKey`, `mimeType`, `filename`, `sizeBytes`);
  // width/height/mimeType are also surfaced as top-level fields. ───────────

  private[engine] def loadImageRowFromBytes(path: String, bytes: Array[Byte]): Either[String, Seq[Row]] = {
    val filename = java.nio.file.Paths.get(path).getFileName.toString
    ImageSourceSupport.dimensionsAndMime(bytes, filename).map { case (width, height, mimeType) =>
      val content: Map[String, Any] = Map(
        "storageKey" -> path,
        "mimeType"   -> mimeType,
        "filename"   -> filename,
        "sizeBytes"  -> bytes.length.toLong
      )
      Seq(
        Map(
          "content"   -> content,
          "filename"  -> filename,
          "sizeBytes" -> bytes.length.toLong,
          "mimeType"  -> mimeType,
          "width"     -> width,
          "height"    -> height
        )
      )
    }
  }

  // ── CSV loader (inline minimal parser to avoid an extra dep) ─────────────

  /** Every CSV consumer materializes the whole file as rows, so a stored file over the row/cell/byte
   *  caps (uploaded before the caps existed) fails here with the limits message instead of
   *  exhausting the heap. */
  private[engine] def csvRowsWithinLimits(c: CsvSource, bytes: Array[Byte]): Future[(Seq[Row], SourceReadStats)] =
    CsvLimits.violation(bytes) match {
      case Some(msg) =>
        Future.failed(new IllegalArgumentException("CSV data source '" + c.name + "' (id=" + c.id.value + "): " + msg))
      case None =>
        Future.successful((loadCsvRowsFromBytes(bytes), SourceReadStats(truncated = false, availableRowCount = None)))
    }

  private def loadCsvRowsFromBytes(bytes: Array[Byte]): Seq[Row] = {
    val content = new String(bytes, StandardCharsets.UTF_8)
    val lines   = content.linesIterator.toVector
    if (lines.isEmpty) return Seq.empty
    val headers = parseCsvLine(lines.head)
    // HEL-1408: a blank cell (empty, quoted-empty, or whitespace-only) is null, missing trailing
    // cells pad with null, and a blank/whitespace-only line is skipped. Non-blank cells are NOT
    // trimmed. Inference/preview read raw strings and are untouched.
    lines.tail.filter(_.trim.nonEmpty).map { line =>
      val values = parseCsvLine(line)
      val padded = values.map(v => if (v.trim.isEmpty) null else v).padTo(headers.size, null: String)
      headers.zip(padded).map { case (h, v) => h -> v.asInstanceOf[Any] }.toMap
    }
  }

  private def parseCsvLine(line: String): Vector[String] = {
    val buf     = mutable.ArrayBuffer.empty[String]
    val sb      = new StringBuilder
    var inQuote = false
    var i       = 0
    while (i < line.length) {
      val c = line(i)
      if (inQuote) {
        if (c == '"') {
          if (i + 1 < line.length && line(i + 1) == '"') {
            sb += '"'; i += 2
          } else {
            inQuote = false; i += 1
          }
        } else {
          sb += c; i += 1
        }
      } else {
        if (c == '"') {
          inQuote = true; i += 1
        } else if (c == ',') {
          buf += sb.toString; sb.clear(); i += 1
        } else {
          sb += c; i += 1
        }
      }
    }
    buf += sb.toString
    buf.toVector
  }
}
