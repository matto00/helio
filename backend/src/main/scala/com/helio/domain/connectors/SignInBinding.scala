package com.helio.domain.connectors

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest

/** HEL-2275 D3: what ties a sign-in (a state, a grant) to the addresses it was made for. Every use of either compares it with the value
 *  computed from the Connector row in hand. Each part is length-prefixed, so no two settings share an encoding. */
object SignInBinding {

  def of(settings: AuthorizationCodeSettings, baseUrl: String): String = {
    val parts = Vector(settings.authorizationUrl, settings.tokenUrl, settings.clientId, settings.scope.getOrElse(""),
      SecretDestination.printableOrigin(baseUrl).getOrElse(baseUrl))
    val encoded = parts.map(p => s"${p.getBytes(UTF_8).length}:$p").mkString
    MessageDigest.getInstance("SHA-256").digest(encoded.getBytes(UTF_8)).map("%02x".format(_)).mkString
  }
}
