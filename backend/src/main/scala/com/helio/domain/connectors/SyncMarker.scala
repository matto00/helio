package com.helio.domain.connectors

import java.time.Instant

/** Where an incremental read should resume (HEL-2181 seam for HEL-606). Sources own the marker; a transport only
 *  carries it. Every read accepts one and, in this change, ignores it: a read with a marker sends the same request or
 *  runs the same query as a read without one. */
sealed trait SyncMarker

object SyncMarker {
  /** Rows changed since this instant (a since-date parameter). */
  final case class Since(at: Instant)     extends SyncMarker
  /** An opaque position token the remote system handed back. */
  final case class Cursor(value: String)  extends SyncMarker
}
