package com.helio.services.sources.formats

import com.helio.services.sources.formats.ObjectFormatLimits.Caps

/** HEL-578 D6/4.3/5.2: reads a Parquet object from stdin through `ObjectFormatParser` with EVERY default (class path
 *  `java.class.path`, the production java binary, the production limits) and prints only the row count or the curated
 *  message. The CI `docker-image` job and the lane run it in the built production image, the only place that proves the
 *  default class path and the native snappy and zstd codecs on musl. */
object ParquetReadCheck {
  def main(args: Array[String]): Unit =
    ObjectFormatParser.parse(System.in.readAllBytes(), ObjectFormat.Parquet, Caps.Default) match {
      case Right(rows) => println(s"rows=${rows.size}")
      case Left(msg)   => println(s"error=$msg")
    }
}
