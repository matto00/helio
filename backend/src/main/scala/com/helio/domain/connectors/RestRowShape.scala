package com.helio.domain.connectors

import com.helio.domain.model.RowShape
import spray.json._

import scala.collection.immutable.ListMap

/** HEL-504 D4: shapes the value found at a REST root selector into row objects, per the source's [[RowShape]].
 *
 *  `HeaderRow`: the value is an array of arrays; the first array names the columns and each later array is one row object keyed by them. A
 *  header cell that is a string is used trimmed; a number or boolean is used as its plain text (`2024` is `"2024"`, `1E+3` is `"1000"`);
 *  `null`, an object or an array is invalid; every name must be non-empty and unique. A missing trailing cell in a row is `null`; a cell past
 *  the last column is ignored. An empty array, or a header row with no cells, is zero rows. Cells keep their JSON type, so the schema
 *  inference types each column. The messages name the problem only, never a cell value. */
private[connectors] object RestRowShape {

  def rows(target: JsValue, shape: RowShape): Either[String, Vector[JsValue]] =
    shape match {
      case RowShape.HeaderRow => headerRow(target)
    }

  private def headerRow(target: JsValue): Either[String, Vector[JsValue]] =
    target match {
      case JsArray(elements) if elements.isEmpty => Right(Vector.empty)
      case JsArray(elements) =>
        elements.head match {
          case JsArray(headerCells) if headerCells.isEmpty => Right(Vector.empty)
          case JsArray(headerCells) =>
            names(headerCells).flatMap { columns =>
              elements.tail.zipWithIndex.foldLeft[Either[String, Vector[JsValue]]](Right(Vector.empty)) {
                case (Right(acc), (JsArray(cells), _)) =>
                  // A `ListMap`, so a row object keeps the sheet's column order (a plain `Map` of over 4 entries loses it).
                  Right(acc :+ JsObject(ListMap(columns.zipWithIndex.map { case (name, i) => name -> cells.lift(i).getOrElse(JsNull) }: _*)))
                case (Right(_), (_, index)) => Left(s"The sheet's row ${index + 2} is not a list of cells")
                case (left, _)              => left
              }
            }
          case _ => Left("The sheet's first row is not a list of column names")
        }
      case _ => Left("The sheet's values are not a list of rows")
    }

  private def names(cells: Vector[JsValue]): Either[String, Vector[String]] =
    cells.zipWithIndex
      .foldLeft[Either[String, Vector[String]]](Right(Vector.empty)) {
        case (Right(acc), (cell, index)) => name(cell, index).map(acc :+ _)
        case (left, _)                   => left
      }
      .flatMap { all =>
        all.diff(all.distinct).headOption match {
          case Some(duplicate) => Left(s"The header row has a duplicate column '$duplicate'")
          case None            => Right(all)
        }
      }

  private def name(cell: JsValue, index: Int): Either[String, String] = {
    val text = cell match {
      case JsString(s)  => Right(s.trim)
      case JsNumber(n)  => Right(n.bigDecimal.toPlainString)
      case JsBoolean(b) => Right(b.toString)
      case _            => Left(s"The header cell ${index + 1} is not text, a number or a boolean")
    }
    text.flatMap(t => if (t.isEmpty) Left(s"The header cell ${index + 1} is empty") else Right(t))
  }
}
