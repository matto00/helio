package com.helio.domain.connectors

/** The base transport a connector kind reads through (HEL-2181). A transport owns auth, retries, rate limits and
 *  timeouts; a source kind (and any brand on top of it) only adds config. The README maps each value to its files. */
sealed abstract class ConnectorTransport(val wire: String)

object ConnectorTransport {
  case object Http   extends ConnectorTransport("http")
  case object Sql    extends ConnectorTransport("sql")
  /** Uploaded or URL-fetched files read from helio's own storage (CSV, text, PDF, image). */
  case object File   extends ConnectorTransport("file")
  /** Rows typed in by the user; nothing is fetched. */
  case object Manual extends ConnectorTransport("manual")
  /** HEL-564: one object read from a user's own bucket (GCS today; S3 slots in as another client of the same reader). */
  case object ObjectStorage extends ConnectorTransport("object_storage")
  /** HEL-604: an outside system sends the rows to helio; nothing is fetched. */
  case object Push extends ConnectorTransport("push")

  val all: Vector[ConnectorTransport] = Vector(Http, Sql, File, Manual, ObjectStorage, Push)
}
