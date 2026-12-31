package com.helio.domain.connectors

/** HEL-2279: the fixed texts of an incremental SQL source (listed in the change's `texts.md`). None echoes a query or a value of the
 *  user's database; a column name the user picked is named. */
object SqlSyncMessages {
  val NoColumn: String          = "Choose the column that shows which rows are new"
  val ColumnWithoutMode: String = "cursorColumn needs syncMode \"incremental\""
  val Limited: String =
    "Remove LIMIT, OFFSET or FETCH from the end of the query: it would hide new rows. Use the row cap instead"
  val NotPlainSelect: String = "Reading only new rows needs a query that starts with SELECT or WITH"
  val DuplicateName: String =
    "The query returns two columns with the same name. Give one of them another name with AS"
  val Parentheses: String = "The parentheses of the query don't match"

  val Unstorable: String = "A row holds a character that can't be stored (U+0000 or half of a character pair)"

  def columnMissing(column: String): String =
    s"The query has no column \"$column\". Choose another column or change the query"
  def typeChanged(column: String): String =
    s"\"$column\" changed its type. Start over on the source's page, or choose another column"
  def nullValues(column: String): String =
    s"\"$column\" is empty in some rows, so new rows can't be found by it. Leave those rows out in the query, or choose another column"

  /** `atLimit`: the row cap is already as high as the store holds, so only the column can change. */
  def tooManyOneValue(column: String, rows: Int, atLimit: Boolean): String = {
    val advice = if (atLimit) "Choose a more exact column" else "Raise the row cap or choose a more exact column"
    val have = if (rows == 1) "row has" else "rows have"
    s"More than $rows $have the same value in \"$column\". $advice"
  }

  def typeNotAllowed(column: String): String =
    s"\"$column\" can't show which rows are new: choose a date, a time stamp or a whole or decimal number column"
  def notFinite(column: String): String =
    s"\"$column\" holds infinity or NaN, so no later row can be newer. Leave those rows out in the query"

  def rowsWouldBeRemoved(rows: Long): String = {
    val noun = if (rows == 1) "row" else "rows"
    s"This change removes the $rows stored $noun. Send clearStoredRows: true to confirm"
  }

  val ClearWithoutChange: String = "clearStoredRows goes with a change of query, cursorColumn or syncMode"
  val ClearNotSql: String        = "clearStoredRows is only for a SQL source"

  val TooManyColumns: String =
    "The stored rows and the new ones together have too many columns or too long column names. Start over, or return fewer columns"
}
