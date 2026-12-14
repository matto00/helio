package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig

import scala.util.{Failure, Success, Try}

/** HEL-2122: the ONE place the stored-query read-only guard decides, run BEFORE any rows-pool claim so a query that can never succeed is refused with the
 *  guard's own message instead of waiting out the claim budget and answering "busy, try again". Called by [[SqlConnectorDriver]] (every direct read and
 *  every unclaimed or group-claimed root read) and by the engine's run loader, which takes a run's group claim before any root reaches the driver.
 *  The in-session re-check (`SqlDriverSendCheck`) needs a live connection and stays after the claim and connect. */
object SqlQueryGate {

  /** `None` when the guard accepts the query. A refusal is a [[SqlQueryRefusedException]]; a throwing guard (a null query) is the thrown exception, which
   *  [[SqlFailureMessage]] maps to the generic failure exactly as it did when the guard ran inside the read. */
  def refusal(config: SqlSourceConfig): Option[Throwable] =
    Try(ReadOnlySqlGuard.check(config.query, config.dialect)) match {
      case Success(Left(msg)) => Some(SqlQueryRefusedException(msg))
      case Success(Right(_))  => None
      case Failure(e)         => Some(e)
    }

  /** The failure message a read of this config would surface for its refusal (the guard's text verbatim, or the generic failure for a throw). */
  def refusalMessage(config: SqlSourceConfig): Option[String] = refusal(config).map(SqlFailureMessage.apply)
}
