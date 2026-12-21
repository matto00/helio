package com.helio.services.sources.formats

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.CsvLimits

/** The bounds of the object-format parse layer and the one message every breach returns (HEL-578 D7). */
object ObjectFormatLimits {

  /** Every bound as a value, so a test passes small ones; only [[Caps.Default]] reads the process-wide globals.
   *  `maxChildOutputBytes` bounds what the Parquet child may write: 40 MiB. */
  final case class Caps(maxBytes: Long, maxRows: Long, maxCells: Long, maxJsonValues: Long, maxChildOutputBytes: Long)

  object Caps {
    val ChildOutputBytes: Long = 41943040L

    lazy val Default: Caps = Caps(
      maxBytes            = CsvLimits.maxBytes,
      maxRows             = CsvLimits.maxRows,
      maxCells            = CsvLimits.maxCells,
      maxJsonValues       = SourceReadLimits.MaxJsonValues,
      maxChildOutputBytes = ChildOutputBytes
    )
  }

  /** Names the format and every limit that applies to it. */
  def message(format: ObjectFormat, caps: Caps): String = {
    val base = s"${format.label} object is too large: objects are limited to ${caps.maxBytes / 1048576} MiB (${caps.maxBytes} bytes), " +
      s"${caps.maxRows} rows and ${caps.maxCells} cells (rows x columns)"
    format match {
      case ObjectFormat.Csv     => base
      case ObjectFormat.Json | ObjectFormat.Ndjson => s"$base and ${caps.maxJsonValues} JSON values"
      case ObjectFormat.Parquet =>
        s"$base, ${caps.maxJsonValues} values, and a Parquet file must also fit in memory once decoded (a small file can decode to far more than its size)"
    }
  }
}
