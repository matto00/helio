package com.helio.domain.connectors

import com.helio.domain.model.UserId

import scala.concurrent.Future

/** HEL-504 D5: the domain seam through which an `oauth2` Connector gets its bearer token. `Left` is a curated, token-free
 *  message that reaches the user as the read's error. An implementation lives outside the domain (`services/googlesheets`). */
trait ConnectorTokenSource {
  def accessTokenFor(owner: UserId, provider: String): Future[Either[String, String]]
}
