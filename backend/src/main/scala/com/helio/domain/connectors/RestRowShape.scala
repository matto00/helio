package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.RowShape
import org.slf4j.LoggerFactory
import spray.json._

import java.math.BigDecimal
import scala.collection.immutable.VectorMap

/** HEL-504 D4: shapes the value found at a REST root selector into row objects, per the source's [[RowShape]].
 *
 *  `HeaderRow`: the value is an array of arrays; the first array names the columns and each later array is one row object keyed by them. A
 *  header cell that is a string is used trimmed; a number or boolean is used as its plain text (`2024` is `"2024"`, `1E+3` is `"1000"`);
 *  `null`, an object or an array is invalid; every name must be non-empty and unique. A missing trailing cell in a row is `null`; a cell past
 *  the last column is ignored. HEL-518: a cell that is exactly `""` (how Google sends a blank cell inside a row) is `null` too, so a column with
 *  a blank is nullable and keeps the type of its other cells; whitespace-only text is kept. An empty array, or a header row with no cells, is
 *  zero rows. Other cells keep their JSON type, so the schema inference types each column. The messages name the problem only, never a cell value.
 *
 *  HEL-2203: nothing is built before it is bounded (see [[SourceReadLimits]]'s header-row limits, checked in the order of [[headerRow]]), and
 *  only the first `maxRows` rows are built; the reply's row count is still reported. */
private[connectors] object RestRowShape {

  private val log = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])

  /** A refusal is logged: its text is fixed (positions only), and it is what the server keeps of a reply it could not shape. */
  def rows(target: JsValue, shape: RowShape, maxRows: Int): Either[String, RowsRead] =
    (shape match {
      case RowShape.HeaderRow => headerRow(target, maxRows)
    }).left.map { refusal => log.warn("A header row was refused: {}", refusal); refusal }

  /** The length of `n.toPlainString`, worked out from its precision and scale: a number such as `1E+1500000000` is a few bytes of JSON and
   *  billions of characters written out, so it is measured before it is ever expanded. */
  def plainLength(n: BigDecimal): Long = {
    val precision = n.precision().toLong
    val scale     = n.scale().toLong
    val digits =
      if (scale <= 0L) { if (n.signum() == 0) 1L else precision - scale }
      else math.max(precision, scale + 1L) + 1L
    if (n.signum() < 0) digits + 1L else digits
  }

  private def headerRow(target: JsValue, maxRows: Int): Either[String, RowsRead] =
    target match {
      case JsArray(elements) if elements.isEmpty => Right(RowsRead.Empty)
      case JsArray(elements) =>
        elements.head match {
          case JsArray(headerCells) if headerCells.isEmpty => Right(RowsRead.Empty)
          case JsArray(headerCells) =>
            val available = (elements.size - 1).toLong
            val toBuild   = math.min(maxRows.toLong, available)
            for {
              columns <- bounded(headerCells, toBuild)
              _       <- cellLists(elements.tail)
            } yield RowsRead(elements.tail.iterator.take(toBuild.toInt).map(row => shaped(columns, row)).toVector, available)
          case _ => Left(GoogleSheetsMessages.HeaderNotNames)
        }
      case _ => Left(GoogleSheetsMessages.ValuesNotRows)
    }

  /** The names, after every bound that can be checked from the header and the number of rows to build: column count, each name, duplicates,
   *  names sharing a hash code, cells, then the names' text over the rows. */
  private def bounded(headerCells: Vector[JsValue], toBuild: Long): Either[String, Vector[String]] =
    if (headerCells.size > SourceReadLimits.MaxHeaderColumns) Left(SourceReadLimits.HeaderColumnsMessage)
    else
      names(headerCells).flatMap { columns =>
        if (SourceReadLimits.tooManySameHash(columns)) Left(SourceReadLimits.HeaderSameHashMessage)
        else if (columns.size.toLong * toBuild > SourceReadLimits.MaxJsonValues) Left(SourceReadLimits.HeaderCellsMessage)
        else if (columns.iterator.map(_.length.toLong).sum * toBuild > SourceReadLimits.MaxResponseBytesCeiling) Left(SourceReadLimits.HeaderTextMessage)
        else Right(columns)
      }

  /** Every row of the reply must be a list of cells, including the rows past the row limit: this reads types and builds nothing. */
  private def cellLists(rows: Vector[JsValue]): Either[String, Unit] =
    rows.indexWhere(!_.isInstanceOf[JsArray]) match {
      case -1    => Right(())
      case index => Left(GoogleSheetsMessages.rowNotCells(index + 2))
    }

  /** A `VectorMap` keeps the sheet's column order and hashes its keys, so a row of many columns is not built or looked up in quadratic time. */
  private def shaped(columns: Vector[String], row: JsValue): JsValue = {
    val cells = row.asInstanceOf[JsArray].elements
    JsObject(VectorMap.from(columns.iterator.zipWithIndex.map { case (name, i) => name -> blankAsNull(cells.lift(i).getOrElse(JsNull)) }))
  }

  /** HEL-518: Google sends a blank cell inside a row as `""` (and omits trailing blanks), so the exact empty string is a table cell with nothing
   *  in it and reads as `null`. Whitespace is a value someone typed and is kept. It replaces one value with the shared `JsNull`: nothing is built. */
  private def blankAsNull(cell: JsValue): JsValue = cell match {
    case JsString("") => JsNull
    case other        => other
  }

  private def names(cells: Vector[JsValue]): Either[String, Vector[String]] =
    cells.zipWithIndex
      .foldLeft[Either[String, Vector[String]]](Right(Vector.empty)) {
        case (Right(acc), (cell, index)) => name(cell, index).map(acc :+ _)
        case (left, _)                   => left
      }
      .flatMap { all =>
        all.diff(all.distinct).headOption match {
          case Some(duplicate) =>
            // The first two places of the first name that repeats, counted as in the other header texts.
            val first = all.indexOf(duplicate)
            Left(GoogleSheetsMessages.headerCellsRepeat(first + 1, all.indexOf(duplicate, first + 1) + 1))
          case None => Right(all)
        }
      }

  private def name(cell: JsValue, index: Int): Either[String, String] = {
    val tooLong = Left(SourceReadLimits.headerNameMessage(index + 1))
    val text: Either[String, String] = cell match {
      case JsString(s)                                                                  => Right(s.trim)
      case JsNumber(n) if plainLength(n.bigDecimal) > SourceReadLimits.MaxHeaderNameChars => tooLong
      case JsNumber(n)                                                                  => Right(n.bigDecimal.toPlainString)
      case JsBoolean(b)                                                                 => Right(b.toString)
      case _                                                                            => Left(GoogleSheetsMessages.headerCellNotText(index + 1))
    }
    text.flatMap(t =>
      if (t.length > SourceReadLimits.MaxHeaderNameChars) tooLong
      else if (t.isEmpty) Left(GoogleSheetsMessages.headerCellEmpty(index + 1))
      else Right(t)
    )
  }
}
