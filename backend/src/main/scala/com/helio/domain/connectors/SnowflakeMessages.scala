package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags

/** HEL-542 D3: the fixed refusal texts of a Snowflake read's limits and replies. The ones that are read limits are recognised by
 *  `SourceReadLimits.isLimitError`, so a run or preview keeps their own status. Input-free. */
object SnowflakeMessages {

  val TotalMessage: String =
    "The Snowflake result is larger than the 192 MB one Snowflake read may hold; lower the source's row cap, or change the query to select fewer or narrower columns"
  val ValueMessage: String =
    "The Snowflake result holds a value of more than 4,000,000 characters, which a Snowflake read does not accept; change the query to select a shorter value (for example with LEFT())"
  val ReplyMessage: String =
    "Snowflake's replies passed the 256 MiB one read may receive; lower the source's row cap, or change the query to select fewer or narrower columns"
  val IncompleteMessage: String = "Snowflake returned an incomplete result; try again, or narrow the query"
  val EarlyRowsMessage: String  = "Snowflake sent more than 8 MiB of rows before their column names, which a read does not accept"

  val MalformedReply: String         = "Snowflake sent a reply that could not be read"
  val NoSchemaMessage: String        = "Snowflake returned rows without a schema"
  val DuplicateColumnMessage: String = "The query returns two columns with the same name; give one of them another name with AS"

  private val limits = Set(TotalMessage, ValueMessage, ReplyMessage, IncompleteMessage, EarlyRowsMessage, FeatureFlags.SnowflakeSourceOffMessage)

  def isLimitError(message: String): Boolean = limits.contains(message)
}
