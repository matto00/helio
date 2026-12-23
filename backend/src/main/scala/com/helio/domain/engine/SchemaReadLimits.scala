package com.helio.domain.engine

/** HEL-2215: the limits on the column list a REST reply may produce. Referenced from [[SourceReadLimits.isLimitError]]; the messages are fixed
 *  strings built from constants only, so no key or value of a reply is ever quoted. */
object SchemaReadLimits {

  /** D1: the most different column names one reply may produce, counted where the flattener records a column. Sleeper's player dictionary needs
   *  656,710; an opt-in body holds at most 750,000 JSON values and every column needs a value, so the cap never binds an opt-in read. */
  val MaxReplyColumns: Int = 750000

  val TooManyColumnsMessage: String =
    s"The response has more than $MaxReplyColumns different fields to make columns from; set the root selector to a part of the response with fewer " +
      "fields, or narrow the response"

  /** D3: an estimate larger than the whole rows pool; the pool's size is not quoted, so the text does not change with the deployment. */
  val TooWideMessage: String =
    "The response's fields would take more than 352 MB to list as columns; set the root selector to a part of the response with fewer fields, " +
      "or narrow the response"

  /** D2 (driver ruling `split-held-transient`): bytes of the shared rows pool a reply's column list takes, `A x columns + B x columnNameChars + C`.
   *  Each coefficient is the task 1.2 fit (`measurements.md`, `SchemaChargeEstimateSpec`) rounded UP to whole bytes, so each charge is at least
   *  1.10 x the measured peak of every shape: MiB per million columns and per million name characters become bytes per column and per character.
   *  [[heldBytes]] is what a request keeps until its response is written (the schema and the written vector, at rest); [[buildBytes]] is the whole
   *  building peak, charged as a transient before the column list is built and released when it is; [[saveBytes]] is the save's extra (column AST,
   *  String and UTF-8 bytes), a phase charge released when the upsert completes. */
  private val ConstantBytes: Long = 1L << 20

  def heldBytes(columns: Int, columnNameChars: Long): Long  = 117L * columns + 8L * columnNameChars + ConstantBytes
  def buildBytes(columns: Int, columnNameChars: Long): Long = 286L * columns + 8L * columnNameChars + ConstantBytes
  def saveBytes(columns: Int, columnNameChars: Long): Long  = 158L * columns + 7L * columnNameChars + ConstantBytes

  /** D3: the unit's small up-front claim, the only acquisition in a request that waits: [[heldBytes]] at 1,000 columns of 64 characters. */
  val SchemaClaimBytes: Long = heldBytes(1000, 1000L * 64L)

  def isLimitError(e: String): Boolean = e == TooManyColumnsMessage || e == TooWideMessage
}
