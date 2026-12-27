package com.helio.services.twitch

import com.helio.services.auth.EncryptedSecretBackend

/** HEL-2257: what `ApiRoutes` needs to build the Twitch grant. Production sets only the three optional settings; a spec passes its own HTTP client
 *  (pointed at a loopback fake; Twitch is never called) and key backend. */
final case class TwitchSettings(
    clientId: Option[String] = None,
    clientSecret: Option[String] = None,
    redirectUri: Option[String] = None,
    http: Option[TwitchHttp] = None,
    secretBackend: Option[EncryptedSecretBackend] = None
) {
  override def toString: String = "TwitchSettings(<redacted>)"
}

object TwitchSettings {

  /** The environment variables; all optional. While one is missing the `twitchSource` flag resolves off. */
  val EnvNames: Vector[String] = Vector("TWITCH_CLIENT_ID", "TWITCH_CLIENT_SECRET", "TWITCH_REDIRECT_URI")

  def fromEnv(env: Map[String, String]): TwitchSettings = {
    def value(name: String) = env.get(name).map(_.trim).filter(_.nonEmpty)
    TwitchSettings(value("TWITCH_CLIENT_ID"), value("TWITCH_CLIENT_SECRET"), value("TWITCH_REDIRECT_URI"))
  }
}
