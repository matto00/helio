package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags

/** HEL-2257 D7: every text a Twitch read can end with. None quotes a Twitch reply. `SourceReadLimits.isLimitError` recognises them all through
 *  [[isMessage]], so a run shows the text instead of "Pipeline execution failed"; `isBusyError` calls [[isUpstream]], so a direct request
 *  answers `503` when Twitch is failing and `422` for everything the user can act on or must wait out. A text with a variable part is matched by
 *  its fixed prefix. */
object TwitchMessages {

  // HEL-2283: the one place a read text sends people. "The source's owner" keeps it true for an editor of a shared pipeline, who has no
  // source page to go to.
  private val OnSourcePage = "on the source's page, under Sources"

  val NotConnected: String = s"Twitch is not connected. The source's owner can connect Twitch $OnSourcePage"
  val Reconnect: String    = s"Twitch access was revoked or expired. The source's owner can reconnect Twitch $OnSourcePage"
  val Unavailable: String  = "Twitch is unavailable right now; try again shortly"
  val Unreadable: String   = "Twitch sent an answer Helio could not read; try again shortly"
  val Off: String          = FeatureFlags.TwitchSourceOffMessage

  // A create has no source yet, so its refusals name Add source.
  val ConnectToCreate: String   = "Twitch is not connected. Connect Twitch in Add source, under Twitch"
  val ReconnectToCreate: String = "Twitch access was revoked or expired. Reconnect Twitch in Add source, under Twitch"

  private val RateLimitedPrefix  = "Twitch is limiting how often Helio can read"
  private val WrongAccountPrefix = "This source reads the Twitch channel "

  def rateLimited(seconds: Option[Long]): String =
    s"$RateLimitedPrefix. Try again " + seconds.fold("shortly")(s => s"in about $s ${if (s == 1) "second" else "seconds"}")

  def wrongAccount(channel: String): String =
    s"$WrongAccountPrefix$channel, but another Twitch account is connected. The source's owner can reconnect Twitch as $channel $OnSourcePage"

  def isUpstream(err: String): Boolean = err == Unavailable || err == Unreadable

  def isMessage(err: String): Boolean =
    isUpstream(err) || Set(NotConnected, Reconnect, ConnectToCreate, ReconnectToCreate, Off).contains(err) ||
      err.startsWith(RateLimitedPrefix) || err.startsWith(WrongAccountPrefix)
}
