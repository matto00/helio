package com.helio.services.sources

import com.helio.domain.connectors.{JsonValueScan, RestRootSelector}
import com.helio.domain.engine.{JsonFlattener, SchemaField, SchemaInferenceEngine, SourceReadLimits}
import org.apache.pekko.util.ByteString
import spray.json._

import java.nio.charset.{CodingErrorAction, StandardCharsets}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-604: a delivered body to the rows and schema that are stored, with every bound checked before the next, larger thing is built. Pure:
 *  the caller holds the capacity (priced by [[estimate]]) around [[read]]. No message quotes the payload, and no parse failure is ever logged:
 *  a parser's message quotes the body. */
object WebhookPayloadReader {

  val MaxBodyBytes: Int = 2 * 1024 * 1024
  val MaxDepth: Int     = 64
  val MaxRows: Int      = 10000
  val MaxColumns: Int   = 1000

  /** `schema` is `None` for an empty delivery, which keeps the source's columns. */
  final case class Payload(rows: String, rowCount: Int, byteCount: Int, schema: Option[Vector[SchemaField]])

  sealed abstract class Rejection(val status: Int, val message: String)
  case object NotJson extends Rejection(400, s"The body is not valid JSON, is not UTF-8, or is nested more than $MaxDepth levels deep")
  case object TooDense extends Rejection(422, "The body holds too many values to read safely; send fewer rows or fields")
  case object SelectorMiss extends Rejection(422, "The body does not match the source's root selector")
  case object NotRows extends Rejection(422, "The payload must be a JSON object or an array of objects (at the root selector, when the source has one)")
  case object TooManyRows extends Rejection(422, s"A delivery may hold at most $MaxRows rows")
  case object TooManyColumns extends Rejection(422, s"A delivery may hold at most $MaxColumns columns")
  case object TooManySameHash
      extends Rejection(422, s"Too many field names share one hash code (more than ${SourceReadLimits.MaxSameHashNames}); rename some fields")
  case object NamesTooLong extends Rejection(422, "The payload's nested field names are too long to flatten")
  case object BadCharacters extends Rejection(422, "Names and values must not contain U+0000, U+FFFF or an unpaired surrogate")

  /** The estimated heap of the parsed body, from an allocation-free scan of its bytes. */
  def estimate(body: ByteString): Long = {
    val n = JsonValueScan.scanWide(body, Long.MaxValue / 4)
    SourceReadLimits.estimateParseBytes(n.values, n.keys, body.length.toLong, n.width)
  }

  def read(body: ByteString, rootSelector: Option[String]): Either[Rejection, Payload] =
    for {
      json    <- parse(body)
      read    <- RestRootSelector.bounded(json, rootSelector, rowShape = None, maxRows = Int.MaxValue, readerName = "Webhook source",
                   onMismatch = "delivery refused, the stored rows are kept").left.map(_ => SelectorMiss)
      rows    <- objectRows(read.rows)
      _       <- Either.cond(rows.size <= MaxRows, (), TooManyRows)
      _       <- Either.cond(rows.forall(storable), (), BadCharacters)
      schema  <- schemaOf(rows)
    } yield {
      val stored = JsArray(rows).compactPrint
      Payload(stored, rows.size, stored.getBytes(StandardCharsets.UTF_8).length, schema)
    }

  private def parse(body: ByteString): Either[Rejection, JsValue] =
    for {
      text <- orNotJson {
        val decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(body.asByteBuffer).toString
      }
      // Before the parser sees it: spray reads a raw U+FFFF as end of input, so a body complete before one would be accepted and the rest
      // silently dropped. The escaped form parses, and is refused with every other such character by the walk of the rows.
      _    <- Either.cond(text.indexOf(0xffff) < 0, (), BadCharacters)
      // spray counts the scalar inside the innermost container as a level of its own, so its limit is one more than the containers allowed.
      json <- orNotJson(JsonParser(ParserInput(text), JsonParserSettings.default.withMaxDepth(MaxDepth + 1)))
    } yield json

  // Every non-fatal failure, not only spray's `ParsingException`: `1e99999999999` is a `NumberFormatException`.
  private def orNotJson[A](step: => A): Either[Rejection, A] =
    Try(step).toEither.left.map {
      case NonFatal(_) => NotJson
      case fatal       => throw fatal
    }

  private def objectRows(rows: Vector[JsValue]): Either[Rejection, Vector[JsObject]] = {
    val objects = rows.collect { case o: JsObject => o }
    Either.cond(objects.size == rows.size, objects, NotRows)
  }

  /** No U+0000 (jsonb refuses it, in a column name and in a run's snapshot of a value), no U+FFFF (spray's parser reads it as end of input, so
   *  the stored text could not be parsed again) and no unpaired surrogate (encoding turns it into `?`, which can merge two names) in any name
   *  or value. Recursion is bounded by the parser's depth limit. */
  private def storable(value: JsValue): Boolean = value match {
    case JsString(s)  => storableText(s)
    case JsObject(fs) => fs.forall { case (k, v) => storableText(k) && storable(v) }
    case JsArray(es)  => es.forall(storable)
    case _            => true
  }

  /** Also the create's check of a root selector. */
  private[helio] def storableText(s: String): Boolean = {
    var i  = 0
    var ok = true
    while (ok && i < s.length) {
      val c = s.charAt(i)
      if (c == 0.toChar || c == 0xffff.toChar || Character.isLowSurrogate(c)) ok = false
      else if (Character.isHighSurrogate(c)) {
        ok = i + 1 < s.length && Character.isLowSurrogate(s.charAt(i + 1))
        i += 1
      }
      i += 1
    }
    ok
  }

  private def schemaOf(rows: Vector[JsObject]): Either[Rejection, Option[Vector[SchemaField]]] =
    if (rows.isEmpty) Right(None)
    else
      JsonFlattener.detectColumns(rows).left.map {
        case SourceReadLimits.FlattenSameHashMessage    => TooManySameHash
        case SourceReadLimits.NestedNamesTooLongMessage => NamesTooLong
        case _                                          => TooManyColumns
      }.flatMap { counted =>
        if (counted.columns > MaxColumns) Left(TooManyColumns)
        else
          SchemaInferenceEngine.fromJson(JsArray(rows)).left.map(_ => NamesTooLong: Rejection).map(s => Some(SchemaInferenceFacade.toSchemaFields(s)))
      }
}
