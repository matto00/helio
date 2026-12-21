package com.helio.services.sources.formats

import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import spray.json._

import java.nio.charset.StandardCharsets
import scala.util.control.NonFatal

/** One JSON document: rows are the object elements of a top-level array, or a top-level object as the only row, the
 *  selection `SchemaInferenceEngine.jsonRows` applies (HEL-578 D4). The value budget is counted before parsing (D5a). */
private[formats] object JsonDocumentRows {

  def parse(bytes: Array[Byte], caps: Caps): Either[String, Vector[JsValue]] = {
    val limits = ObjectFormatLimits.message(ObjectFormat.Json, caps)
    if (ObjectFormatParser.overValueBudget(bytes, caps)) Left(limits)
    else
      parseDocument(bytes).flatMap { doc =>
        doc match {
          case _: JsArray | _: JsObject =>
            val rows = SchemaInferenceEngine.jsonRows(doc)
            if (rows.size.toLong > caps.maxRows || rows.map(_.fields.size.toLong).sum > caps.maxCells) Left(limits)
            else Right(rows)
          case _ => Left("The JSON object must hold an array of objects or a single object at its top level")
        }
      }
  }

  private def parseDocument(bytes: Array[Byte]): Either[String, JsValue] =
    try Right(new String(bytes, StandardCharsets.UTF_8).parseJson)
    catch { case NonFatal(_) => Left("The JSON object is not valid JSON") }
}
