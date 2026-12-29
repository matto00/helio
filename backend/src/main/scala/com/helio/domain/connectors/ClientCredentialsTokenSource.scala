package com.helio.domain.connectors

import com.helio.domain.model.{Connector, ConnectorId}

import java.util.UUID
import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-595 D4: the domain seam through which an `oauth2_client_credentials` Connector gets its access token. Its key is a Connector, unlike
 *  [[ConnectorTokenSource]]'s (an owner and a provider). The implementation is `services/oauth`. */
trait ClientCredentialsTokenSource {

  /** `secret` decrypts the Connector's credential and is called only when a token has to be fetched. `Left` is a fixed message. */
  def token(connector: Connector, settings: ClientCredentialsSettings, secret: () => Future[Either[String, String]]): Future[Either[String, IssuedToken]]

  /** The API refused `token`: it is dropped if it is still the cached one. */
  def refused(connector: Connector, token: IssuedToken): Unit

  /** The Connector's secret is no longer what it was (re-keyed, changed to `none`, deleted): nothing held for it stays, and a fetch in
   *  progress is not cached. */
  def forget(connectorId: ConnectorId): Unit
}

object ClientCredentialsTokenSource {
  /** At least the longest one read can run: the paging deadline (120 s), and the unpaged read's request timeout (60 s) plus the greatest
   *  retry wait a source may allow (120 s). A spec compares it with those constants. */
  val LongestRead: FiniteDuration = 180.seconds
}

/** A token as one read got it. `fromCache` is false when this read fetched it or joined a fetch in progress. `redact` is what an error text
 *  of the API must not show: the token, and the client secret in the forms it travels in. */
final case class IssuedToken(
    value: String,
    fromCache: Boolean,
    redact: Vector[String] = Vector.empty,
    // HEL-2275: for a sign-in token, which stored token this is, and whether the API had refused it when it was read.
    generation: Option[UUID] = None,
    wasRefused: Boolean = false
) {
  override def toString: String = s"IssuedToken(<redacted>,fromCache=$fromCache)"
}
