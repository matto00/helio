package com.helio.domain.connectors

import com.helio.domain.model.Connector

import scala.concurrent.Future

/** What follows an API's 401: whether one more attempt can help, and the fixed text the read ends with when it does not succeed (`None`
 *  keeps the API's own error). */
final case class SignInRefusal(repeat: Boolean, message: Option[String])

/** HEL-2275 D6: the domain seam through which an `oauth2_authorization_code` Connector gets the access token of its owner's sign-in. The
 *  implementation is `services/oauth`. */
trait AuthorizationCodeTokenSource {

  /** `secret` decrypts the Connector's credential (the client secret). `Left` is a fixed message. */
  def token(connector: Connector, settings: AuthorizationCodeSettings, secret: () => Future[Either[String, String]]): Future[Either[String, IssuedToken]]

  /** The API answered 401 to `token`; `repeated` says that was the repeat of a refused read. */
  def refused(connector: Connector, token: IssuedToken, repeated: Boolean): Future[SignInRefusal]

  /** A read succeeded with a token the API had refused before. */
  def succeeded(connector: Connector, token: IssuedToken): Future[Unit]
}
