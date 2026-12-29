package com.helio.services.oauth

import com.helio.domain.connectors.{AuthorizationCodeRules, ConnectorAuthShape, SignInBinding}
import com.helio.domain.model.Connector
import com.helio.infrastructure.persistence.sources.ConnectorGrant

/** HEL-2275 D10: what a response says about a Connector's sign-in. `state` is `signed_in` or `needs_sign_in`; `reason` (with the latter)
 *  is `not_signed_in`, `ended` or `refused`. */
final case class ConnectorSignInStatus(state: String, reason: Option[String], signedInAt: Option[String]) {
  def needsSignIn: Boolean = state == ConnectorSignInStatus.NeedsSignIn
}

object ConnectorSignInStatus {

  val SignedIn    = "signed_in"
  val NeedsSignIn = "needs_sign_in"

  private def needs(reason: String, signedInAt: Option[String] = None) = ConnectorSignInStatus(NeedsSignIn, Some(reason), signedInAt)

  /** `None` for every other auth type. `grant` is the Connector's row in `connector_oauth_grants`. */
  def of(connector: Connector, grant: Option[ConnectorGrant]): Option[ConnectorSignInStatus] = {
    val shape = ConnectorAuthShape.parse(connector.config)
    if (shape.authType != AuthorizationCodeRules.AuthType) None
    else Some(grant.fold(needs("not_signed_in")) { g =>
      val usable = shape.authorizationCode.exists(s => SignInBinding.of(s, connector.baseUrl) == g.boundTo) &&
        g.accessCredentialId.isDefined && !(g.refreshCredentialId.isEmpty && g.expired)
      val since = Some(g.signedInAt.toString)
      if (!usable) needs("ended")
      else if (g.refused) needs("refused", since)
      else ConnectorSignInStatus(SignedIn, None, since)
    })
  }
}
