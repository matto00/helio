package com.helio.services

import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}

import scala.annotation.tailrec

/** HEL-1964 D3: the one mapping from a refused source read to a service error, so every route that reads a source answers the same status for the same
 *  refusal. A transient refusal (the instance's read pool, the connector owner's slots, and Twitch (HEL-2257) or Google Sheets (HEL-2266) failing) answers 503 with a
 *  retry-after, so a 503 is not server capacity only. Every other limit refusal is the caller's source configuration or its data: 422, message unchanged. Anything else (an HTTP error, an unreachable host) is the upstream failing: it is
 *  left to the caller, which answers 502 where it always did. */
object SourceReadRefusal {

  private def refusal(message: String, busy: Boolean): ServiceError =
    if (busy) ServiceError.ServiceUnavailable(message, SourceReadLimits.BusyRetryAfterSeconds) else ServiceError.UnprocessableEntity(message)

  /** The refusal a raw connector error text stands for, or `None` when it is not a limit refusal. */
  def fromConnectorError(err: String): Option[ServiceError] =
    if (SourceReadLimits.isLimitError(err)) Some(refusal(err, SourceReadLimits.isBusyError(err))) else None

  /** [[fromConnectorError]], or 502 for an upstream failure: the replacement of the `BadGateway(err)` of every source-reading `Left(err)` site. */
  def connectorFailure(err: String): ServiceError = fromConnectorError(err).getOrElse(ServiceError.BadGateway(err))

  /** [[connectorFailure]] for a read whose limit message names the source (`Source "x": ...`). The raw `err` is classified first: the named text no longer
   *  starts with the fixed prefix [[SourceReadLimits.isLimitError]] matches. An upstream failure is shown unnamed, as it always was. */
  def namedConnectorFailure(err: String, sourceName: String): ServiceError =
    fromConnectorError(err) match {
      case Some(_) => refusal(SourceReadLimits.forSource(sourceName, err), SourceReadLimits.isBusyError(err))
      case None    => ServiceError.BadGateway(err)
    }

  /** The refusal carried by a failed read: a [[SourceReadLimitException]] on `ex` or its cause chain, shown with `message` (which names the source). */
  @tailrec
  def fromThrowable(ex: Throwable, message: String): Option[ServiceError] = ex match {
    case null                       => None
    case limit: SourceReadLimitException => Some(refusal(message, limit.busy))
    case other if other.getCause eq other => None
    case other                      => fromThrowable(other.getCause, message)
  }
}
