package com.helio.infrastructure.http

import org.apache.pekko.actor.{ActorSystem => ClassicSystem}
import org.apache.pekko.http.scaladsl.settings.{ClientConnectionSettings, ConnectionPoolSettings}

/** HEL-595: outbound replies are never quoted in the log. Every outbound Pekko connection is built from these settings, in which the HTTP
 *  library's illegal-header warnings are off for every header. Headers are parsed as with the defaults. Client side only; the server's own
 *  request parsing is configured in `application.conf`. */
object OutboundClientSettings {

  def quiet(settings: ClientConnectionSettings): ClientConnectionSettings =
    settings.withParserSettings(settings.parserSettings.withIllegalHeaderWarnings(false))

  /** The default pool settings, quiet; for a client that sets nothing else. */
  def pool(system: ClassicSystem): ConnectionPoolSettings = {
    val settings = ConnectionPoolSettings(system)
    settings.withConnectionSettings(quiet(settings.connectionSettings))
  }
}
