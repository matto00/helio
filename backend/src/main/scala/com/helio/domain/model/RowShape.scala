package com.helio.domain.model

/** HEL-504: how a REST source's response rows are shaped before they become row objects. `None` on a config keeps today's
 *  behaviour (the rows of the root selector as they are). */
sealed abstract class RowShape(val wire: String)

object RowShape {

  /** The value at the root selector is an array of arrays: the first names the columns, each later one is a row (Google Sheets). */
  case object HeaderRow extends RowShape("header_row")

  val All: Vector[RowShape] = Vector(HeaderRow)

  def parse(raw: String): Option[RowShape] = All.find(_.wire == raw)
}
