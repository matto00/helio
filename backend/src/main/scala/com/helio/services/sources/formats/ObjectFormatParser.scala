package com.helio.services.sources.formats

import com.helio.domain.connectors.JsonValueScan
import com.helio.services.sources.DataSourceCsvSupport
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.util.ByteString
import spray.json.JsValue

import scala.util.control.NonFatal

/** Bytes plus a format to rows, one JSON object per row, for the GCS and S3 connectors (HEL-578). Every failure is a
 *  curated `Left` for the fetch-error envelope; nothing here throws. Callers read the contract in the connectors README
 *  ("Parsing object bytes"): refuse an object over `caps.maxBytes` before reading it, and call this inside a large read
 *  permit, on a blocking dispatcher, because a Parquet object blocks for up to 15 s. */
object ObjectFormatParser {

  def parse(bytes: Array[Byte], explicit: Option[String], objectKey: String, caps: Caps): Either[String, Vector[JsValue]] =
    ObjectFormat.resolve(explicit, objectKey).flatMap(format => parse(bytes, format, caps))

  def parse(
      bytes:  Array[Byte],
      format: ObjectFormat,
      caps:   Caps = Caps.Default,
      child:  ParquetChildProcess.Settings = ParquetChildProcess.Settings.Default
  ): Either[String, Vector[JsValue]] =
    try {
      if (bytes.length.toLong > caps.maxBytes) Left(ObjectFormatLimits.message(format, caps))
      else
        format match {
          case ObjectFormat.Csv     => CsvObjectRows.parse(bytes, caps)
          case ObjectFormat.Json    => textFirst(bytes, format)(JsonDocumentRows.parse(bytes, caps))
          case ObjectFormat.Ndjson  => textFirst(bytes, format)(NdjsonRows.parse(bytes, caps))
          case ObjectFormat.Parquet => ParquetRows.parse(bytes, caps, child)
        }
    } catch {
      case NonFatal(_) => Left(s"The ${format.label} object could not be read")
    }

  /** Strict UTF-8 only, then `rows`. The JSON value budget is not applied here: `rows` (the JSON and NDJSON parsers) counts
   *  values without parsing, since a small body can hold millions of them. */
  private def textFirst(bytes: Array[Byte], format: ObjectFormat)(rows: => Either[String, Vector[JsValue]]): Either[String, Vector[JsValue]] =
    if (!DataSourceCsvSupport.isValidUtf8(bytes)) Left(notUtf8(format))
    else rows

  private[formats] def notUtf8(format: ObjectFormat): String = s"The ${format.label} object is not valid UTF-8 text"

  /** The D5a count: true when `bytes` hold more JSON values than the budget. */
  private[formats] def overValueBudget(bytes: Array[Byte], caps: Caps): Boolean =
    JsonValueScan.count(ByteString.fromArrayUnsafe(bytes), caps.maxJsonValues) > caps.maxJsonValues
}
