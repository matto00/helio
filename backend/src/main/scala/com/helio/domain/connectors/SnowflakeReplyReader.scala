package com.helio.domain.connectors

import com.fasterxml.jackson.core.async.ByteArrayFeeder
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.fasterxml.jackson.core.{JsonFactory, JsonFactoryBuilder, JsonParser, JsonProcessingException, JsonToken, StreamReadConstraints}

/** HEL-542 D3: the totals of one read. `replyBytes` counts every part and status reply after expansion, `heldBytes` the priced rows, `cellChars`
 *  one value, `earlyRowBytes` the rows kept raw until their metadata arrives. */
final case class SnowflakeLimits(replyBytes: Long, heldBytes: Long, cellChars: Int, earlyRowBytes: Long)

object SnowflakeLimits {
  private val Mb = 1024L * 1024L
  val Default: SnowflakeLimits = SnowflakeLimits(replyBytes = 256 * Mb, heldBytes = 192 * Mb, cellChars = 4000000, earlyRowBytes = 8 * Mb)
}

/** What a reply says besides its rows. */
private[connectors] final case class SnowflakeReply(code: Option[String], handle: Option[String], partitions: Option[Int])

/** HEL-542 D2: reads one SQL API reply as it arrives (Jackson's non-blocking parser) and hands its columns and rows to `sink` one piece at a
 *  time. Nothing but the value being parsed is buffered: a value longer than `limits.cellChars` fails while it is still arriving. Once the sink is
 *  full the rest is left unread. One instance reads one reply. */
private[connectors] final class SnowflakeReplyReader(sink: SnowflakeReplySink, limits: SnowflakeLimits) {

  private val parser: JsonParser = SnowflakeReplyReader.factory(limits.cellChars).createNonBlockingByteArrayParser()
  private val feeder             = parser.getNonBlockingInputFeeder.asInstanceOf[ByteArrayFeeder]

  private sealed trait Where
  private case object Start      extends Where
  private case object Top        extends Where
  private case object Meta       extends Where
  private case object RowType    extends Where
  private case object Column     extends Where
  private case object Partitions extends Where
  private case object Data       extends Where
  private case object Row        extends Where
  private case object Closed     extends Where

  private var where: Where  = Start
  private var key           = ""
  private var skipDepth     = 0
  private var code          = Option.empty[String]
  private var handle       = Option.empty[String]
  private var partitions    = Option.empty[Int]
  private var partitionSeen = 0

  private var columnName     = ""
  private var columnType     = ""
  private var columnNullable = true
  private var columnScale    = 0

  private var cells      = 0
  private var earlyRow   = Vector.empty[String]
  private var earlyRows  = Vector.empty[Vector[String]]
  private var earlyBytes = 0L

  private var failure: Option[String] = None

  def done: Boolean = sink.hasColumns && sink.full

  def feed(bytes: Array[Byte]): Either[String, Unit] = {
    if (failure.isEmpty && !done)
      guarded {
        feeder.feedInput(bytes, 0, bytes.length)
        drain()
      }
    failure.toLeft(())
  }

  /** The reply's end: a reply that was not closed is refused, unless the sink already has all it wants. */
  def finish(): Either[String, SnowflakeReply] = {
    if (failure.isEmpty && !done)
      guarded {
        feeder.endOfInput()
        drain()
        if (where != Closed) failure = Some(SnowflakeMessages.MalformedReply)
        else if (earlyRows.nonEmpty) failure = Some(SnowflakeMessages.NoSchemaMessage)
      }
    failure.toLeft(SnowflakeReply(code, handle, partitions))
  }

  private def guarded(body: => Unit): Unit =
    try body
    catch {
      case e: StreamConstraintsException =>
        failure = Some(if (e.getMessage.startsWith("String value length")) SnowflakeMessages.ValueMessage else SnowflakeMessages.MalformedReply)
      case _: JsonProcessingException => failure = Some(SnowflakeMessages.MalformedReply)
    }

  private def drain(): Unit = {
    var token = parser.nextToken()
    while (failure.isEmpty && token != null && token != JsonToken.NOT_AVAILABLE) {
      accept(token)
      token = if (failure.isEmpty && !done) parser.nextToken() else null
    }
  }

  private def fail(text: String): Unit = failure = Some(text)

  private def check(outcome: Either[String, Unit]): Unit = outcome.left.foreach(fail)

  private def accept(token: JsonToken): Unit =
    if (skipDepth > 0) {
      if (token.isStructStart) skipDepth += 1 else if (token.isStructEnd) skipDepth -= 1
    } else
      where match {
        case Start      => if (token == JsonToken.START_OBJECT) where = Top else fail(SnowflakeMessages.MalformedReply)
        case Top        => top(token)
        case Meta       => meta(token)
        case RowType    => rowType(token)
        case Column     => column(token)
        case Partitions => partition(token)
        case Data       => data(token)
        case Row        => row(token)
        case Closed     => fail(SnowflakeMessages.MalformedReply)
      }

  private def skip(token: JsonToken): Unit = if (token.isStructStart) skipDepth = 1

  private def text(token: JsonToken): Option[String] = if (token == JsonToken.VALUE_STRING) Some(parser.getText) else None

  private def top(token: JsonToken): Unit = token match {
    case JsonToken.FIELD_NAME => key = parser.currentName
    case JsonToken.END_OBJECT => where = Closed
    case JsonToken.START_OBJECT if key == "resultSetMetaData" => where = Meta
    case JsonToken.START_ARRAY if key == "data" => where = Data
    case _ =>
      key match {
        case "code" =>
          code = text(token)
          if (code.contains(SnowflakeReplyReader.IncompleteCode)) fail(SnowflakeMessages.IncompleteMessage)
        case "statementHandle" => handle = text(token)
        case _                 => ()
      }
      skip(token)
  }

  private def meta(token: JsonToken): Unit = token match {
    case JsonToken.FIELD_NAME => key = parser.currentName
    case JsonToken.END_OBJECT => where = Top
    case JsonToken.START_ARRAY if key == "rowType" => where = RowType
    case JsonToken.START_ARRAY if key == "partitionInfo" => where = Partitions
    case _ => skip(token)
  }

  private def rowType(token: JsonToken): Unit = token match {
    case JsonToken.START_OBJECT =>
      columnName = ""; columnType = ""; columnNullable = true; columnScale = 0
      where = Column
    case JsonToken.END_ARRAY =>
      where = Meta
      if (!sink.hasColumns) {
        check(sink.columnsDone())
        replayEarlyRows()
      }
    case _ => fail(SnowflakeMessages.MalformedReply)
  }

  private def column(token: JsonToken): Unit = token match {
    case JsonToken.FIELD_NAME => key = parser.currentName
    case JsonToken.END_OBJECT =>
      where = RowType
      if (!sink.hasColumns) check(sink.column(SfColumn(columnName, columnType, columnNullable, columnScale)))
    case _ =>
      key match {
        case "name"     => text(token).foreach(columnName = _)
        case "type"     => text(token).foreach(columnType = _)
        case "nullable" => columnNullable = token != JsonToken.VALUE_FALSE
        case "scale"    => if (token == JsonToken.VALUE_NUMBER_INT) columnScale = parser.getValueAsInt
        case _          => ()
      }
      skip(token)
  }

  private def partition(token: JsonToken): Unit = token match {
    case JsonToken.START_OBJECT => partitionSeen += 1; skipDepth = 1
    case JsonToken.END_ARRAY    => partitions = Some(partitionSeen); where = Meta
    case _                      => fail(SnowflakeMessages.MalformedReply)
  }

  /** Prices what is kept raw at the heap it takes (a row's objects even when it has no cell), against `earlyRowBytes` and the rows pool. */
  private def holdEarly(heap: Long): Unit = {
    val bytes = math.ceil(BigQueryRowEstimate.HeapMargin * heap).toLong
    if (earlyBytes + bytes > limits.earlyRowBytes) fail(SnowflakeMessages.EarlyRowsMessage)
    else sink.holdEarly(bytes).fold(fail, _ => earlyBytes += bytes)
  }

  private def data(token: JsonToken): Unit = token match {
    case JsonToken.START_ARRAY =>
      cells = 0; earlyRow = Vector.empty; where = Row
      if (!sink.hasColumns) holdEarly(BigQueryRowEstimate.RowBase)
    case JsonToken.END_ARRAY   => where = Top
    case _                     => fail(SnowflakeMessages.MalformedReply)
  }

  private def row(token: JsonToken): Unit = token match {
    case JsonToken.END_ARRAY =>
      where = Data
      if (sink.hasColumns) check(sink.endRow(cells)) else earlyRows = earlyRows :+ earlyRow
    case JsonToken.START_ARRAY | JsonToken.START_OBJECT => fail(SnowflakeMessages.MalformedReply)
    case _ =>
      val raw = if (token == JsonToken.VALUE_NULL) null else parser.getText
      if (sink.hasColumns) check(sink.cell(cells, raw))
      else {
        val text = if (raw == null) 0L else BigQueryRowEstimate.stringHeap(raw.length.toLong, BigQueryRowEstimate.width(raw))
        holdEarly(BigQueryRowEstimate.FieldEntry + text)
        if (failure.isEmpty) earlyRow = earlyRow :+ raw
      }
      cells += 1
  }

  private def replayEarlyRows(): Unit = {
    val rows = earlyRows.iterator
    while (failure.isEmpty && !sink.full && rows.hasNext) {
      val values = rows.next()
      var i      = 0
      while (failure.isEmpty && i < values.length) { check(sink.cell(i, values(i))); i += 1 }
      if (failure.isEmpty) check(sink.endRow(values.length))
    }
    earlyRows = Vector.empty
    sink.releaseEarly(earlyBytes)
    earlyBytes = 0L
  }
}

private[connectors] object SnowflakeReplyReader {

  /** Snowflake's code for a result it could not return whole, sent with `200`. */
  val IncompleteCode: String = "391908"

  /** Field names are not canonicalised or interned: they come from the reply. */
  private def factory(maxString: Int): JsonFactory =
    new JsonFactoryBuilder()
      .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
      .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
      .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(maxString).build())
      .build()
}
