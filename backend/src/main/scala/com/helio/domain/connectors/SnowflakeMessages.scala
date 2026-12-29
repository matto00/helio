package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags

/** HEL-542 D3: the fixed refusal texts of a Snowflake read's limits and replies. The ones that are read limits are recognised by
 *  `SourceReadLimits.isLimitError`, so a run or preview keeps their own status. Input-free. */
object SnowflakeMessages {

  /** A saved Snowflake source can't be edited, so advice to change its query or row cap has to say that a new source is needed. */
  private val NewSource = "a saved Snowflake source can't be changed, so create a new one with"

  val TotalMessage: String =
    s"The Snowflake result is larger than the 192 MB one Snowflake read may hold; $NewSource a lower row cap or a query that selects fewer or narrower columns"
  val ValueMessage: String =
    s"The Snowflake result holds a value of more than 4,000,000 characters, which a Snowflake read does not accept; $NewSource a query that selects a shorter value (for example with LEFT())"
  val ReplyMessage: String =
    s"Snowflake's replies passed the 256 MiB one read may receive; $NewSource a lower row cap or a query that selects fewer or narrower columns"
  val IncompleteMessage: String =
    "Snowflake returned an incomplete result; try again, or create a new source with a narrower query (a saved source's query can't be changed)"
  val EarlyRowsMessage: String  = "Snowflake sent more than 8 MiB of rows before their column names, which a read does not accept"

  val MalformedReply: String         = "Snowflake sent a reply that could not be read"
  val NoSchemaMessage: String        = "Snowflake returned rows without a schema"
  val DuplicateColumnMessage: String =
    "The query returns two columns with the same name; give one of them another name with AS (a saved source's query can't be changed, so create a new source)"

  private val limits = Set(TotalMessage, ValueMessage, ReplyMessage, IncompleteMessage, EarlyRowsMessage, FeatureFlags.SnowflakeSourceOffMessage)

  def isLimitError(message: String): Boolean = limits.contains(message)
}
