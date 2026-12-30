package com.helio.domain.engine

/** HEL-2284: the refusals of a `gcs` or `s3` source for too many or too long nested names. The shared texts advise setting the root selector,
 *  which a file source does not have. Registered with [[SourceReadLimits.isLimitError]]; fixed text, so nothing of the file is quoted. */
object FileSourceMessages {

  val NamesTooLongMessage: String =
    "The nested field names in the source's data are too long to flatten (a parent's name is repeated for every field under it); " +
      "use shorter names or less nesting, or lower the source's row cap"

  val TooManyColumnsMessage: String =
    s"The source's data has more than ${SchemaReadLimits.MaxReplyColumns} different fields to make columns from; " +
      "use data with fewer fields, or lower the source's row cap"

  /** Listing stored columns, not reading the file: the row cap does not change a stored list, and a second wide edit of one set reaches this too. */
  val TooWideMessage: String =
    "The source's fields would take more than 352 MB to list as columns; use data with fewer fields, or edit fewer sources at once"

  /** A `bigquery` or `snowflake` source has no root selector either; what it can change is its row cap and its query or table (HEL-2321). */
  val QueryNamesTooLongMessage: String =
    "The nested field names in the source's data are too long to flatten (a parent's name is repeated for every field under it); " +
      "use shorter names or less nesting in the data, lower the source's row cap, or read a query or table with fewer of them"

  val QueryTooManyColumnsMessage: String =
    s"The source's data has more than ${SchemaReadLimits.MaxReplyColumns} different fields to make columns from; " +
      "read a query or table with fewer fields, or lower the source's row cap"

  private val queryWording: Map[String, String] = Map(
    SourceReadLimits.FlattenSameHashMessage    -> SourceReadLimits.HeaderSameHashMessage,
    SourceReadLimits.NestedNamesTooLongMessage -> QueryNamesTooLongMessage,
    SchemaReadLimits.TooManyColumnsMessage     -> QueryTooManyColumnsMessage
  )

  /** [[of]] for a query source. */
  def ofQuery(err: String): String = queryWording.getOrElse(err, err)

  private val wording: Map[String, String] = Map(
    SourceReadLimits.FlattenSameHashMessage    -> SourceReadLimits.HeaderSameHashMessage,
    SourceReadLimits.NestedNamesTooLongMessage -> NamesTooLongMessage,
    SchemaReadLimits.TooManyColumnsMessage     -> TooManyColumnsMessage,
    SchemaReadLimits.TooWideMessage            -> TooWideMessage
  )

  /** The file wording of a shared refusal; any other text passes through. */
  def of(err: String): String = wording.getOrElse(err, err)

  def isMessage(err: String): Boolean =
    err == NamesTooLongMessage || err == TooManyColumnsMessage || err == TooWideMessage || err == QueryNamesTooLongMessage || err == QueryTooManyColumnsMessage
}
