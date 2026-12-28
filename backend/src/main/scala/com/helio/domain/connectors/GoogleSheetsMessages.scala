package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags

/** HEL-2266: every fixed text a Google Sheets read can end with, and the only place such a text is written. None quotes Google's reply, a
 *  token, a sheet or column name or an address. `SourceReadLimits.isLimitError` recognises them all through [[isMessage]], so a run shows the
 *  text instead of "Pipeline execution failed"; `isBusyError` calls [[isUpstream]], so a direct request answers `503` when Google Sheets is
 *  unavailable and `422` for every other one. A text is matched WHOLE, so an upstream text that starts like one of ours is not taken for one.
 *  `GoogleSheetsMessagesSpec` fails when a text here is not recognised. */
object GoogleSheetsMessages {

  // The one place a connect text sends people (HEL-2293 moves it to the source's page). "The source's owner" keeps it true for an editor of a
  // shared pipeline: the read uses the owner's account.
  private val WhereToConnect = "in Add source, under Google Sheets"

  val Reconnect: String    = s"Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets $WhereToConnect"
  val NotConnected: String = s"Google Sheets is not connected. The source's owner can connect Google Sheets $WhereToConnect"
  val Unavailable: String  = "Google Sheets is unavailable right now; try again shortly"
  val Off: String          = FeatureFlags.GoogleSheetsOffMessage

  val ProviderNotSupported: String = "This connector's OAuth provider is not supported"
  val NotConfigured: String        = "Google Sheets reads are not configured on this server"
  val WrongAddress: String         = "A Google Sheets connector may only read from the Google Sheets API"
  val OnlyGet: String              = "Google Sheets sources are read-only: only GET requests are allowed"
  val NoBody: String               = "Google Sheets sources are read-only: a request body is not allowed"
  val NoPagination: String         = "Google Sheets sources do not support pagination"

  // The shape of a header-row read. A plain REST source with `rowShape` `header_row` answers the same texts.
  val HeaderNotNames: String = "The sheet's first row is not a list of column names"
  val ValuesNotRows: String  = "The sheet's values are not a list of rows"

  /** `n` in the three texts below is a position in the reply, never a value from it. */
  def rowNotCells(n: Int): String       = s"The sheet's row $n is not a list of cells"
  def headerCellNotText(n: Int): String = s"The header cell $n is not text, a number or a boolean"
  def headerCellEmpty(n: Int): String   = s"The header cell $n is empty"

  private val Exact: Set[String] = Set(
    Reconnect, NotConnected, Unavailable, Off, ProviderNotSupported, NotConfigured, WrongAddress, OnlyGet, NoBody, NoPagination,
    HeaderNotNames, ValuesNotRows
  )

  private val Numbered = List(
    """The sheet's row \d+ is not a list of cells""".r,
    """The header cell \d+ is not text, a number or a boolean""".r,
    """The header cell \d+ is empty""".r
  )

  def isUpstream(err: String): Boolean = err == Unavailable

  def isMessage(err: String): Boolean = Exact.contains(err) || Numbered.exists(_.pattern.matcher(err).matches())
}
