package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags

/** HEL-2266: every fixed text a Google Sheets read can end with, and the only place such a text is written. None quotes Google's reply, a
 *  token, a sheet or column name or an address. `SourceReadLimits.isLimitError` recognises them all through [[isMessage]], so a run shows the
 *  text instead of "Pipeline execution failed"; `isBusyError` calls [[isUpstream]], so a direct request answers `503` when Google Sheets is
 *  unavailable or getting too many requests and `422` for every other one. A text is matched WHOLE, so an upstream text that starts like one
 *  of ours is not taken for one.
 *  `GoogleSheetsMessagesSpec` fails when a text here is not recognised. */
object GoogleSheetsMessages {

  // The one place a connect text sends people. "The source's owner" keeps every step true for an editor of a shared pipeline: the read uses
  // the owner's account, and a text cannot know who reads it.
  private val WhereToConnect = "on the source's page, under Sources"

  // HEL-2293: the source's page offers Reconnect exactly when a read's text holds "reconnect Google Sheets" (`GoogleSheetsConnectionNotice`),
  // so only a text that reconnecting can cure may hold those words: `Reconnect` and `NoAccess`.
  val Reconnect: String   = s"Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets $WhereToConnect"
  val NotConnected: String = s"Google Sheets is not connected. The source's owner can connect Google Sheets $WhereToConnect"

  // HEL-2313: what Google's `403`, `404` and `400` to a read end in, decided from the status alone.
  val NoAccess: String =
    "The Google account of the source's owner can't open this sheet. The source's owner can share the sheet with that account, or preview the source under Sources and reconnect Google Sheets with an account that can open it"
  val NotFound: String =
    "Google Sheets can't find this sheet; it may have been deleted. The source's owner can restore it in Google Drive, or choose another sheet in the source's settings, under Sources"
  // Google answers `400` for an Excel file too, with a tab and range that are right.
  val WrongRange: String =
    "Google Sheets can't read this tab and range. The source's owner can check both in the source's settings, under Sources. An Excel file has to be saved as a Google Sheet first"

  // HEL-2331: what Google's `5xx` and a failing token service end in, and what its `429` ends in.
  val Unavailable: String     = "Google Sheets is unavailable right now; try again shortly"
  val TooManyRequests: String = "Google Sheets is getting too many requests right now; try again in a few minutes"
  val Off: String             = FeatureFlags.GoogleSheetsOffMessage

  val ProviderNotSupported: String = "This connector's OAuth provider is not supported"
  val NotConfigured: String        = "Google Sheets reads are not configured on this server"
  val WrongAddress: String         = "A Google Sheets connector may only read from the Google Sheets API"
  val OnlyGet: String              = "Google Sheets sources are read-only: only GET requests are allowed"
  val NoBody: String               = "Google Sheets sources are read-only: a request body is not allowed"
  val NoPagination: String         = "Google Sheets sources do not support pagination"

  // The shape of a header-row read. A plain REST source with `rowShape` `header_row` answers the same texts.
  val HeaderNotNames: String = "The sheet's first row is not a list of column names"
  val ValuesNotRows: String  = "The sheet's values are not a list of rows"

  /** The numbers in the four texts below are positions in the reply, never a value from it. */
  def rowNotCells(n: Int): String                = s"The sheet's row $n is not a list of cells"
  def headerCellNotText(n: Int): String          = s"The header cell $n is not text, a number or a boolean"
  def headerCellEmpty(n: Int): String            = s"The header cell $n is empty"
  def headerCellsRepeat(a: Int, b: Int): String  = s"The header cells $a and $b have the same name. Each column needs its own name"

  private val Exact: Set[String] = Set(
    Reconnect, NotConnected, NoAccess, NotFound, WrongRange, Unavailable, TooManyRequests, Off, ProviderNotSupported, NotConfigured,
    WrongAddress, OnlyGet, NoBody, NoPagination, HeaderNotNames, ValuesNotRows
  )

  private val Numbered = List(
    """The sheet's row \d+ is not a list of cells""".r,
    """The header cell \d+ is not text, a number or a boolean""".r,
    """The header cell \d+ is empty""".r,
    """The header cells \d+ and \d+ have the same name\. Each column needs its own name""".r
  )

  def isUpstream(err: String): Boolean = err == Unavailable || err == TooManyRequests

  def isMessage(err: String): Boolean = Exact.contains(err) || Numbered.exists(_.pattern.matcher(err).matches())
}
