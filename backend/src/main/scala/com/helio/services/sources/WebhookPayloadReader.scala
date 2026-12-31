package com.helio.services.sources

import com.helio.domain.connectors.{JsonValueScan, RestRootSelector}
import com.helio.domain.engine.{JsonFlattener, JsonTextLength, PipelineRowJson, RowKeyHash, RunLimits, SchemaField, SchemaInferenceEngine, SourceReadLimits, StoredRowsPrice}
import com.helio.domain.model.{DataFieldType, StorableJson, StoredJson}
import com.helio.infrastructure.persistence.sources.IncrementalFacts
import org.apache.pekko.util.ByteString
import spray.json._

import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.security.MessageDigest
import scala.collection.immutable.TreeSet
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

  /** The longest number, in characters, a delivered body may hold (spray's own default). */
  val MaxNumberChars: Int = 100

  /** How stored rows (`webhook_payloads.rows`) are parsed, by every reader of them. Both limits EXCEED the ingest ones above because the
   *  stored text is not the delivered text:
   *   - a number is stored in its canonical form, which can be longer than what was sent (`111...1e9` gains a point and `E+103`). With p
   *     digits that form is at most a sign, p digits, a point, `E`, a sign and a 10-digit exponent (it fits 32 bits): p + 14, and p is at
   *     most [[MaxNumberChars]]. The plain forms (`0.00000...`) are at most p + 8.
   *   - rows are stored inside an array, which adds one level to a single object sent at [[MaxDepth]]; spray counts a scalar as a level
   *     of its own, which adds another. */
  val StoredParserSettings: JsonParserSettings =
    JsonParserSettings.default.withMaxNumberCharacters(MaxNumberChars + 14).withMaxDepth(MaxDepth + 2)

  /** THE parse of stored rows: [[StoredParserSettings]] (this store's own limits, not [[StoredJson.parse]]'s wider ones, which bound a
   *  `jsonb` column) with [[StoredJson.readable]]'s reading of a raw U+FFFF. */
  def parseStored(text: String): JsValue = JsonParser(ParserInput(StoredJson.readable(text)), StoredParserSettings)

  private val BodyParserSettings: JsonParserSettings =
    JsonParserSettings.default.withMaxNumberCharacters(MaxNumberChars).withMaxDepth(MaxDepth + 1)

  /** `schema` is `None` for an empty delivery, which keeps the source's columns. `incremental` and `bodyId` (the body's top-level string
   *  `id`, HEL-609) only from [[readIncremental]]. */
  final case class Payload(rows: String, rowCount: Int, byteCount: Int, schema: Option[Vector[SchemaField]],
                           incremental: Option[IncrementalFacts] = None, bodyId: Option[String] = None)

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
  case object Unreadable extends Rejection(422, "The payload holds a value that could not be stored and read back unchanged")
  case object RowTooWide
      extends Rejection(422, s"A row, flattened, would be more than ${RunLimits.MaxRowRenderChars} characters as JSON, too wide for a pipeline run. " +
        "A nested field's name repeats its parent's name; shorten names or text, or send fewer fields in a row")

  /** What this read holds of the text itself, per byte of body, beyond what a JSON read is priced at: the decoded text, the text to store and
   *  its second parse are whole-body buffers, grown by doubling, at two bytes a character once one character is outside Latin-1. A body
   *  that is mostly one long string is where it shows; measured in the change's `measurements.md`. */
  private[sources] val TextBufferBytesPerByte = 6L

  /** The estimated heap of reading the body, from allocation-free scans of its bytes: the parsed tree as every JSON read prices it, plus
   *  what this read makes its numbers hold ([[WebhookNumberHold]]) and its text buffers. */
  def estimate(body: ByteString): Long = {
    val n = JsonValueScan.scanWide(body, Long.MaxValue / 4)
    SourceReadLimits.estimateParseBytes(n.values, n.keys, body.length.toLong, n.width) + WebhookNumberHold.of(body) +
      TextBufferBytesPerByte * body.length
  }

  /** THIS IS WHAT GUARANTEES A STORED DELIVERY CAN BE READ: the exact text to be stored is parsed back with the readers' own settings and
   *  must be the rows it came from, whatever made it differ. It adds nothing to the claim: [[extract]] returns no reference to the first
   *  parsed tree, so the second one takes its place under the same [[estimate]] (which is also why the two are compared by a digest). */
  def read(body: ByteString, rootSelector: Option[String]): Either[Rejection, Payload] = readWith(body, rootSelector, None, None)

  /** HEL-606: [[read]] for a source in `incremental` mode, whose decided paths shape the columns and the width check, and which also needs
   *  the facts the stored delivery is merged and priced by. `key` (HEL-609) is the source id and the key columns: each row's hash is taken from
   *  the stored text read back, so a number that cannot be stored stays [[Unreadable]]. */
  def readIncremental(body: ByteString, rootSelector: Option[String], known: JsonFlattener.KnownPaths,
                      key: Option[(String, Vector[String])] = None): Either[Rejection, Payload] =
    readWith(body, rootSelector, Some(known), key)

  private def readWith(body: ByteString, rootSelector: Option[String], known: Option[JsonFlattener.KnownPaths],
                       key: Option[(String, Vector[String])]): Either[Rejection, Payload] =
    extract(body, rootSelector, known).flatMap { found =>
      readBack(found.stored, found.digest).toRight(Unreadable).map { rows =>
        val facts = known.map { _ =>
          val hashed = key.map { case (sourceId, columns) => RowKeyHash.ofRows(sourceId, columns, rows, found.mapPaths) }
          IncrementalFacts(found.untyped, found.structPaths, found.mapPaths,
            StoredRowsPrice.heapBytes(found.stored, found.repeatedNameChars),
            hashed.map(_.keys), hashed.fold(TreeSet.empty[String])(_.columnsWithValue))
        }
        Payload(found.stored, found.rowCount, found.stored.getBytes(StandardCharsets.UTF_8).length, found.schema, facts, found.bodyId)
      }
    }

  /** What is kept of a parsed body: the text to store, the digest of the rows it must read back as, and the column facts. */
  private final case class Extracted(stored: String, rowCount: Int, schema: Option[Vector[SchemaField]], digest: Array[Byte],
                                     untyped: TreeSet[String], structPaths: TreeSet[String], mapPaths: TreeSet[String], repeatedNameChars: Long,
                                     bodyId: Option[String])

  private final case class Columns(fields: Option[Vector[SchemaField]], untyped: TreeSet[String], counted: Option[JsonFlattener.ColumnCounts])

  private[sources] def readsBack(stored: String, digest: Array[Byte]): Boolean = readBack(stored, digest).isDefined

  /** The rows of the stored text, when they are the rows it came from. */
  private def readBack(stored: String, digest: Array[Byte]): Option[Vector[JsValue]] =
    orNotJson(parseStored(stored)) match {
      case Right(JsArray(rows)) if MessageDigest.isEqual(JsonValueDigest.of(rows), digest) => Some(rows)
      case _                                                                                 => None
    }

  private def extract(body: ByteString, rootSelector: Option[String], known: Option[JsonFlattener.KnownPaths]): Either[Rejection, Extracted] =
    for {
      json    <- parse(body)
      read    <- RestRootSelector.bounded(json, rootSelector, rowShape = None, maxRows = Int.MaxValue, readerName = "Webhook source",
                   onMismatch = "delivery refused, the stored rows are kept").left.map(_ => SelectorMiss)
      rows    <- objectRows(read.rows)
      _       <- Either.cond(rows.size <= MaxRows, (), TooManyRows)
      _       <- Either.cond(rows.forall(storable), (), BadCharacters)
      columns <- columnsOf(rows, known)
    } yield {
      def sorted(paths: Option[Set[String]]) = TreeSet.from(paths.getOrElse(Set.empty))
      Extracted(JsArray(rows).compactPrint, rows.size, columns.fields, JsonValueDigest.of(rows), columns.untyped,
        sorted(columns.counted.map(_.structPaths)), sorted(columns.counted.map(_.mapPaths)), columns.counted.fold(0L)(_.repeatedNameChars),
        known.flatMap(_ => topLevelId(json)))
    }

  private def topLevelId(body: JsValue): Option[String] = body match {
    case JsObject(fields) => fields.get("id").collect { case JsString(s) => s }
    case _                => None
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
      json <- orNotJson(JsonParser(ParserInput(text), BodyParserSettings))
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

  /** [[StorableJson]]'s rule. No number is refused here: the column is `text`, and [[readsBack]] covers numbers. */
  private def storable(value: JsValue): Boolean = StorableJson.problem(value, _ => true).isEmpty

  private def columnsOf(rows: Vector[JsObject], known: Option[JsonFlattener.KnownPaths]): Either[Rejection, Columns] =
    if (rows.isEmpty) Right(Columns(None, TreeSet.empty[String], None))
    else
      JsonFlattener.detectColumns(rows, known).left.map {
        case SourceReadLimits.FlattenSameHashMessage    => TooManySameHash
        case SourceReadLimits.NestedNamesTooLongMessage => NamesTooLong
        case _                                          => TooManyColumns
      }.flatMap { counted =>
        if (counted.columns > MaxColumns) Left(TooManyColumns)
        else
          fieldsOf(rows, known, counted).flatMap { case (fields, untyped) =>
            Either.cond(fitsARun(rows, counted.mapPaths), Columns(Some(fields), untyped, Some(counted)), RowTooWide)
          }
      }

  /** `replace` infers as every JSON source does. `incremental` infers under the paths just counted, records which columns may be null, and
   *  names those that were only null. */
  private def fieldsOf(rows: Vector[JsObject], known: Option[JsonFlattener.KnownPaths], counted: JsonFlattener.ColumnCounts)
      : Either[Rejection, (Vector[SchemaField], TreeSet[String])] =
    if (known.isEmpty)
      SchemaInferenceEngine.fromJson(JsArray(rows)).left.map(_ => NamesTooLong: Rejection)
        .map(s => SchemaInferenceFacade.toSchemaFields(s) -> TreeSet.empty[String])
    else {
      val (inferred, untyped) = SchemaInferenceEngine.fieldsAndUntyped(rows, counted.mapPaths)
      val fields = inferred.map(f => SchemaField(f.name, DataFieldType.asString(f.dataType), Some(f.nullable))).toVector
      Right(fields -> TreeSet.from(untyped))
    }

  /** No row may be wider than a run can write, judged by what the run itself does: the engine flattens the row and measures it. One flattened
   *  row is alive at a time, and the first too wide ends the walk. */
  private def fitsARun(rows: Vector[JsObject], mapPaths: Set[String]): Boolean =
    !rows.exists(row => RunLimits.rowTooWide(JsonTextLength.ofRow(PipelineRowJson.jsRowToRow(row, mapPaths))))
}
