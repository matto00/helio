package com.helio.services.sources.formats

import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import spray.json._

import java.nio.charset.StandardCharsets
import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal

/** Newline-delimited JSON (HEL-578 D5): one object per non-blank line (LF or CRLF). Reading stops at row `maxRows + 1`. */
private[formats] object NdjsonRows {

  def parse(bytes: Array[Byte], caps: Caps): Either[String, Vector[JsValue]] = {
    val limits = ObjectFormatLimits.message(ObjectFormat.Ndjson, caps)
    if (ObjectFormatParser.overValueBudget(bytes, caps)) Left(limits)
    else {
      val rows  = ArrayBuffer.empty[JsValue]
      var cells = 0L
      var error: Option[String] = None
      val lines = new String(bytes, StandardCharsets.UTF_8).linesIterator.zipWithIndex
      while (error.isEmpty && lines.hasNext) {
        val (line, index) = lines.next()
        if (line.trim.nonEmpty)
          parseLine(line) match {
            case Some(obj) =>
              cells += obj.fields.size
              if (rows.size >= caps.maxRows || cells > caps.maxCells) error = Some(limits)
              else rows += obj
            case None => error = Some(s"NDJSON line ${index + 1} is not a valid JSON object")
          }
      }
      error.toLeft(rows.toVector)
    }
  }

  private def parseLine(line: String): Option[JsObject] =
    try line.parseJson match { case o: JsObject => Some(o); case _ => None }
    catch { case NonFatal(_) => None }
}
