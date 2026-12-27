package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags

/** HEL-2257 D7: every text a Twitch read can end with. None quotes a Twitch reply. `SourceReadLimits.isLimitError` recognises them all through
 *  [[isMessage]], so a run shows the text instead of "Pipeline execution failed"; `isBusyError` calls [[isUpstream]], so a direct request
 *  answers `503` when Twitch is failing and `422` for everything the user can act on or must wait out. A text with a variable part is matched by
 *  its fixed prefix. */
object TwitchMessages {

  val NotConnected: String = "Twitch is not connected: connect your Twitch account"
  val Reconnect: String    = "Twitch access was revoked or expired: reconnect your Twitch account"
  val Unavailable: String  = "Twitch is unavailable right now; try again shortly"
  val Unreadable: String   = "Twitch sent an answer Helio could not read; try again shortly"
  val Off: String          = FeatureFlags.TwitchSourceOffMessage

  private val RateLimitedPrefix  = "Twitch is limiting how often Helio can read"
  private val WrongAccountPrefix = "This source reads the Twitch channel "

  def rateLimited(seconds: Option[Long]): String =
    s"$RateLimitedPrefix. Try again " + seconds.fold("shortly")(s => s"in about $s ${if (s == 1) "second" else "seconds"}")

  def wrongAccount(channel: String): String = s"$WrongAccountPrefix$channel; reconnect Twitch with that account"

  def isUpstream(err: String): Boolean = err == Unavailable || err == Unreadable

  def isMessage(err: String): Boolean =
    isUpstream(err) || err == NotConnected || err == Reconnect || err == Off || err.startsWith(RateLimitedPrefix) || err.startsWith(WrongAccountPrefix)
}
