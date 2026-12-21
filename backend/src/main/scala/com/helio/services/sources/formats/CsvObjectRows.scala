package com.helio.services.sources.formats

import com.helio.domain.engine.{CsvRowParser, SourceReadLimits}
import com.helio.services.sources.{CsvLimits, DataSourceCsvSupport}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import spray.json._

/** CSV through the loader a pipeline run reads CSV with (HEL-578 D3), so the rows are the run path's rows. This layer is
 *  stricter in what it accepts: invalid UTF-8, no header row, and an unbalanced quote on any line (the line-based loader would
 *  mis-split such a line) are errors here; the run path keeps its leniency. */
private[formats] object CsvObjectRows {

  def parse(bytes: Array[Byte], caps: Caps): Either[String, Vector[JsValue]] =
    if (!DataSourceCsvSupport.isValidUtf8(bytes)) Left(ObjectFormatParser.notUtf8(ObjectFormat.Csv))
    else {
      val scan = CsvLimits.scan(bytes)
      if (scan.rows > caps.maxRows || scan.cells > caps.maxCells || scan.columns > caps.maxCells) Left(ObjectFormatLimits.message(ObjectFormat.Csv, caps))
      else if (headerBlank(bytes)) Left("The CSV object has no header row")
      else if (CsvLimits.headerViolation(bytes).isDefined) Left(SourceReadLimits.HeaderSameHashMessage) // HEL-2212: this layer's caps are its own, so it asks for the header check itself
      else
        unbalancedQuoteLine(bytes) match {
          case Some(line) => Left(s"The CSV object has an unbalanced quote on line $line")
          case None =>
            Right(CsvRowParser.loadCsvRowsFromBytes(bytes).toVector.map { row =>
              JsObject(row.map { case (k, v) => k -> (if (v == null) JsNull else JsString(v.toString)) })
            })
        }
    }

  private def isBreak(b: Byte): Boolean = b == '\n' || b == '\r'

  private def headerBlank(bytes: Array[Byte]): Boolean = {
    var i = 0
    while (i < bytes.length && !isBreak(bytes(i))) {
      if (bytes(i) != ' ' && bytes(i) != '\t') return false
      i += 1
    }
    true
  }

  /** The 1-based number of the first physical line (LF, CR or CRLF ends a line, as in the loader) with an odd count of quotes. */
  private def unbalancedQuoteLine(bytes: Array[Byte]): Option[Int] = {
    var line   = 1
    var quotes = 0
    var i      = 0
    while (i < bytes.length) {
      val b = bytes(i)
      if (isBreak(b)) {
        if (quotes % 2 != 0) return Some(line)
        if (b == '\r' && i + 1 < bytes.length && bytes(i + 1) == '\n') i += 1
        line += 1
        quotes = 0
      } else if (b == '"') quotes += 1
      i += 1
    }
    if (quotes % 2 != 0) Some(line) else None
  }
}
