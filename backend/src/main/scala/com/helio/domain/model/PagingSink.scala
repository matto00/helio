package com.helio.domain.model

import com.helio.domain.connectors.PagingEarlyStop

import java.time.Instant

/** HEL-1901: one conclusive paged-read observation of a REST source: `stop` is `None` for a read that did not stop
 *  early. `observedAt` is the instant the read's fetch completed. */
final case class PagingObservation(dataSourceId: DataSourceId, dataSourceName: String, stop: Option[PagingEarlyStop], observedAt: Instant)

/** Caller-supplied output parameter (pattern of [[TruncationSink]]): every conclusive REST read of a run, primary or
 *  secondary, is recorded here. An inconclusive read records nothing. */
class PagingSink {
  private var _observations: Vector[PagingObservation] = Vector.empty

  def record(o: PagingObservation): Unit = synchronized { _observations = _observations :+ o }

  def observations: Vector[PagingObservation] = synchronized(_observations)
}

object PagingSink {
  /** Records nothing; the default for every caller that must not set or clear a source warning. */
  val discard: PagingSink = new PagingSink { override def record(o: PagingObservation): Unit = () }
}

/** A run's early stop for one source, as persisted on the run record. */
final case class PagingStopFact(dataSourceId: String, dataSourceName: String, stop: PagingEarlyStop)

/** A REST source's stored warning (HEL-1901). */
final case class PagingWarning(stop: PagingEarlyStop, observedAt: Instant)
