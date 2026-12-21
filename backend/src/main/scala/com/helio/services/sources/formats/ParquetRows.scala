package com.helio.services.sources.formats

import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.ParquetChildProcess._
import spray.json._

import java.nio.charset.StandardCharsets
import scala.util.control.NonFatal

/** HEL-578 D6: Parquet bytes to rows. The parent checks only what is free (the `PAR1` magic at both ends and a footer length
 *  inside the input, which saves a child start on non-Parquet bytes), then decodes in the child and turns the child's exit
 *  code into a curated message. The child's output is untrusted JSON: it goes through the same value count, parse and row and
 *  cell caps as any JSON document. */
private[formats] object ParquetRows {

  private val Magic = "PAR1".getBytes(StandardCharsets.US_ASCII)

  private val NotValid    = "The Parquet object is not a valid Parquet file"
  private val Unsupported = "The Parquet object uses a Parquet feature that is not supported (for example a codec such as brotli, or encryption)"
  private val TooSlow     = "The Parquet object took too long to read"
  private val BusyMessage = "Another Parquet object is being read right now; try again in a moment"
  private val Unreadable  = "The Parquet object could not be read"

  def childArgs(caps: Caps): Seq[String] = Seq(caps.maxRows, caps.maxCells, caps.maxJsonValues).map(_.toString)

  def parse(bytes: Array[Byte], caps: Caps, child: Settings): Either[String, Vector[JsValue]] =
    if (!looksLikeParquet(bytes)) Left(NotValid)
    else {
      val limits = ObjectFormatLimits.message(ObjectFormat.Parquet, caps)
      launch(bytes, childArgs(caps), caps.maxChildOutputBytes, child) match {
        case Exited(ParquetChildMain.ExitOk, out)                      => rowsOf(out, caps, limits)
        case Exited(ParquetChildMain.ExitCap | ParquetChildMain.ExitOutOfMemory, _) | OutputTooLarge => Left(limits)
        case Exited(ParquetChildMain.ExitUnsupported, _)               => Left(Unsupported)
        case Exited(ParquetChildMain.ExitInvalid, _)                   => Left(NotValid)
        case TimedOut                                                  => Left(TooSlow)
        case Busy                                                      => Left(BusyMessage)
        case Exited(_, _) | StartFailed | Interrupted                  => Left(Unreadable)
      }
    }

  private val EncryptedMagic = "PARE".getBytes(StandardCharsets.US_ASCII)

  private def hasMagic(magic: Array[Byte]): Boolean = magic.sameElements(Magic) || magic.sameElements(EncryptedMagic)

  /** `PAR1` (or `PARE`, an encrypted footer, which the child then refuses as unsupported) at both ends, and a little-endian
   *  footer length that fits between them. */
  private def looksLikeParquet(b: Array[Byte]): Boolean = {
    val n = b.length
    if (n < 12 || !hasMagic(b.take(4)) || !hasMagic(b.takeRight(4))) false
    else {
      val len = (b(n - 8) & 0xffL) | ((b(n - 7) & 0xffL) << 8) | ((b(n - 6) & 0xffL) << 16) | ((b(n - 5) & 0xffL) << 24)
      len > 0 && len <= n - 12L
    }
  }

  private def rowsOf(out: Array[Byte], caps: Caps, limits: String): Either[String, Vector[JsValue]] =
    if (ObjectFormatParser.overValueBudget(out, caps)) Left(limits)
    else
      try new String(out, StandardCharsets.UTF_8).parseJson match {
        case JsArray(rows) if rows.size.toLong > caps.maxRows => Left(limits)
        case JsArray(rows) if rows.collect { case o: JsObject => o.fields.size.toLong }.sum > caps.maxCells => Left(limits)
        case JsArray(rows) => Right(rows)
        case _             => Left(Unreadable)
      } catch { case NonFatal(_) => Left(Unreadable) }
}
