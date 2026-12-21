package com.helio.domain.engine

import PipelineRowJson.Row
import java.nio.charset.StandardCharsets
import scala.collection.mutable

/** The CSV loader the run path reads rows with, moved verbatim out of `EngineFileParseOps` (HEL-578) so the object-format
 *  parse layer reads CSV bytes exactly as a pipeline run does. Inline minimal parser to avoid an extra dep. */
object CsvRowParser {

  def loadCsvRowsFromBytes(bytes: Array[Byte]): Seq[Row] = {
    val content = new String(bytes, StandardCharsets.UTF_8)
    val lines   = content.linesIterator.toVector
    if (lines.isEmpty) return Seq.empty
    val headers = parseCsvLine(lines.head)
    // HEL-1408: a blank cell (empty, quoted-empty, or whitespace-only) is null, missing trailing
    // cells pad with null, and a blank/whitespace-only line is skipped. Non-blank cells are NOT
    // trimmed. Inference and preview read raw strings and keep them (their own loaders, `SchemaInferenceEngine.csvDataCells`
    // and `parseRfc4180Row`, apply the same header-width bound, so a stored line is never wider than the header there either).
    lines.tail.filter(_.trim.nonEmpty).map { line =>
      val values = dataLineCells(line, headers.size)
      val padded = values.map(v => if (v.trim.isEmpty) null else v).padTo(headers.size, null: String)
      headers.zip(padded).map { case (h, v) => h -> v.asInstanceOf[Any] }.toMap
    }
  }

  /** The cells of one DATA line that are kept: no more than the header is wide (the zip below dropped the rest anyway). */
  private[engine] def dataLineCells(line: String, headerWidth: Int): Vector[String] = parseCsvLine(line, headerWidth)

  /** Cells of one line, at most `maxCells` of them: a cell past the cut-off is not read at all (not even its quotes, which
   *  can only affect cells after it). */
  def parseCsvLine(line: String, maxCells: Int = Int.MaxValue): Vector[String] = {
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
          // HEL-578: cells past the header's width are dropped by the caller, so they are never stored
          if (buf.size >= maxCells) return buf.toVector
        } else {
          sb += c; i += 1
        }
      }
    }
    buf += sb.toString
    buf.toVector
  }
}
