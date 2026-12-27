package com.helio.logging

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.filter.Filter
import ch.qos.logback.core.spi.FilterReply

/** HEL-595: outbound replies are never quoted in the log. Drops the HTTP library's failure event for a client reply it cannot read. Only a
 *  Pekko logger's event is dropped: one carrying an `IllegalResponseException`, or, when it carries no exception, one that starts as the
 *  client's reply stage failure does. Every other event passes, other "Error in stage" lines included. The request
 *  still fails, and Helio's own line names the exception class. Wired into both appenders in `logback.xml`, as a plain `<filter>`. */
class UnreadableReplyFilter extends Filter[ILoggingEvent] {
  override def decide(event: ILoggingEvent): FilterReply = {
    val thrown = Option(event.getThrowableProxy).map(_.getClassName)
    if (UnreadableReplyFilter.matches(event.getLoggerName, thrown, event.getFormattedMessage)) FilterReply.DENY
    else FilterReply.NEUTRAL
  }
}

object UnreadableReplyFilter {
  private val LoggerPrefix = "org.apache.pekko"
  private val Exception    = "org.apache.pekko.http.scaladsl.model.IllegalResponseException"
  private val Message      = "Error in stage [org.apache.pekko.http.impl.engine.client.OutgoingConnectionBlueprint$PrepareResponse"

  def matches(loggerName: String, thrown: Option[String], message: String): Boolean =
    loggerName != null && loggerName.startsWith(LoggerPrefix) &&
      thrown.fold(message != null && message.startsWith(Message))(_ == Exception)
}
