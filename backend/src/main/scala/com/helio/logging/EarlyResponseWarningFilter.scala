package com.helio.logging

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.filter.Filter
import ch.qos.logback.core.spi.FilterReply

/** HEL-1859 CR1: drops exactly Pekko HTTP's `Sending an 2xx 'early' response before end of request for <full URL with
 *  query> received...` WARN, and nothing else. The server layer writes it whenever a route answers 2xx before the request
 *  body has been read (the report endpoint answers `204` to every ignored input, including an oversized or a stalled body),
 *  once per request, outside any budget, with the whole request URL, query included. The route cannot prevent or see it,
 *  so it is dropped at the appender (`logback.xml`, both the `json` and the `plain` one). Any other event, including any
 *  other WARN of the same Pekko logger, passes. A plain `<filter>`, not an `<if>` (see the HEL-1128 note in `logback.xml`). */
class EarlyResponseWarningFilter extends Filter[ILoggingEvent] {
  override def decide(event: ILoggingEvent): FilterReply =
    if (EarlyResponseWarningFilter.matches(event.getLoggerName, event.getFormattedMessage)) FilterReply.DENY
    else FilterReply.NEUTRAL
}

object EarlyResponseWarningFilter {
  private val LoggerPrefix = "org.apache.pekko"
  private val Message      = "Sending an 2xx 'early' response before end of request"

  def matches(loggerName: String, message: String): Boolean =
    loggerName != null && loggerName.startsWith(LoggerPrefix) && message != null && message.startsWith(Message)
}
