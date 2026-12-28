package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.DataFieldType
import spray.json.{JsObject, JsValue}

import java.util.HashSet
import scala.collection.immutable.VectorMap

/** What a reply reader hands its result to, piece by piece. A `Left` stops the read. */
private[connectors] trait SnowflakeReplySink {
  def hasColumns: Boolean
  /** True once no further row is wanted. */
  def full: Boolean
  def column(c: SfColumn): Either[String, Unit]
  def columnsDone(): Either[String, Unit]
  /** `raw` is the cell's text, `null` for a SQL null. */
  def cell(index: Int, raw: String): Either[String, Unit]
  def endRow(cells: Int): Either[String, Unit]
  /** A row or cell kept raw because its columns have not arrived: `bytes` of heap, charged like a kept one. */
  def holdEarly(bytes: Long): Either[String, Unit]
  /** The raw rows were turned into kept ones, or dropped. */
  def releaseEarly(bytes: Long): Unit
}

private[connectors] object SnowflakeReplySink {
  /** For a statement whose result is not wanted (`EXPLAIN`): the reply is read for its header only. */
  val Discard: SnowflakeReplySink = new SnowflakeReplySink {
    def hasColumns: Boolean                                 = true
    def full: Boolean                                       = false
    def column(c: SfColumn): Either[String, Unit]           = Right(())
    def columnsDone(): Either[String, Unit]                 = Right(())
    def cell(index: Int, raw: String): Either[String, Unit] = Right(())
    def endRow(cells: Int): Either[String, Unit]            = Right(())
    def holdEarly(bytes: Long): Either[String, Unit]        = Right(())
    def releaseEarly(bytes: Long): Unit                     = ()
  }
}

/** HEL-542 D3: the rows one Snowflake read holds. Each column and each cell is priced when it is complete, checked against the read's total and
 *  charged to the shared rows pool BEFORE it is kept ([[CountedRows]]), so a row of many large cells stops in the middle of the row. The
 *  prices are `BigQueryRowEstimate`'s, the built objects being the same. */
private[connectors] final class SnowflakeHeldRows(account: RowsAccount, budgetBytes: Long, val want: Int)
    extends CountedRows(account, budgetBytes, SnowflakeMessages.TotalMessage)
    with SnowflakeReplySink {

  import BigQueryRowEstimate.{FieldEntry, HeapMargin, RowBase, numberHeap, stringHeap, width}

  private val SchemaFieldBytes = 200L
  private val MinTimestamp     = 32L

  private var columns: Vector[SfColumn]        = Vector.empty
  private var described                        = false
  private var row: Vector[(String, JsValue)]   = Vector.empty

  def schema: Vector[SfColumn] = lock.synchronized(columns)
  def hasColumns: Boolean      = lock.synchronized(described)
  def full: Boolean            = size >= want

  def column(c: SfColumn): Either[String, Unit] = lock.synchronized {
    take(SchemaFieldBytes + 2L * (c.name.length + c.tpe.length)).map(_ => columns = columns :+ c)
  }

  def columnsDone(): Either[String, Unit] = lock.synchronized {
    // The same-hash refusal first: the duplicate check below hashes every name.
    if (SourceReadLimits.tooManySameHash(columns.map(_.name))) Left(SourceReadLimits.HeaderSameHashMessage)
    else {
      val names = new HashSet[String]()
      if (!columns.forall(c => names.add(c.name))) Left(SnowflakeMessages.DuplicateColumnMessage)
      else { described = true; Right(()) }
    }
  }

  private def price(c: SfColumn, raw: String): Long =
    if (raw == null) 0L
    else {
      def text = stringHeap(raw.length.toLong, width(raw))
      SnowflakeTypes.dataType(c) match {
        case DataFieldType.BooleanType                             => 0L
        case DataFieldType.IntegerType | DataFieldType.FloatType   => math.max(numberHeap(raw.length), text)
        case DataFieldType.TimestampType                           => stringHeap(math.max(raw.length.toLong, MinTimestamp), width(raw))
        case _                                                     => text
      }
    }

  def cell(index: Int, raw: String): Either[String, Unit] = lock.synchronized {
    if (index >= columns.length) Left(SnowflakeMessages.MalformedReply)
    else {
      val c = columns(index)
      if (index == 0) row = Vector.empty
      val heap = FieldEntry + price(c, raw) + (if (index == 0) RowBase else 0L)
      take(math.ceil(HeapMargin * heap).toLong).map(_ => row = row :+ (c.name -> SnowflakeTypes.value(c, raw)))
    }
  }

  def endRow(cells: Int): Either[String, Unit] = lock.synchronized {
    if (cells != columns.length) Left(SnowflakeMessages.MalformedReply)
    else {
      keep(JsObject(VectorMap.from(row)))
      row = Vector.empty
      Right(())
    }
  }

  def holdEarly(bytes: Long): Either[String, Unit] = take(bytes)
  def releaseEarly(bytes: Long): Unit              = release(bytes)

  override def close(): Unit = lock.synchronized { super.close(); row = Vector.empty }
}
