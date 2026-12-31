package com.helio.domain.connectors

import com.helio.domain.model.UserId

import scala.concurrent.Future

/** HEL-504 D5: the domain seam through which an `oauth2` Connector gets its bearer token. `Left` is a curated, token-free
 *  message that reaches the user as the read's error. An implementation lives outside the domain (`services/googlesheets`). */
trait ConnectorTokenSource {
  def accessTokenFor(owner: UserId, provider: String): Future[Either[String, String]]

  /** HEL-2293: the API answered `401` to `token`, which this source handed out. An implementation may check the grant behind it, at most one
   *  check per owner at a time and (HEL-2331) at most one per owner in 10 minutes. The read does not wait: its answer is already decided. */
  def refused(owner: UserId, provider: String, token: String): Future[Unit] = Future.unit
}
