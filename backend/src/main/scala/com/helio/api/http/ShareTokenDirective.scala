package com.helio.api.http

import org.apache.pekko.http.scaladsl.server.{Directive1, Directives}

/** HEL-1861: where a dashboard share token is read from on the public dashboard routes. The `X-Share-Token` request
 *  header wins (the share viewer sends it, so the token stays out of every API URL and out of URL-recording logs); an
 *  empty header counts as absent; the `token` query parameter stays a fallback for existing links, embeds and cached
 *  clients. The header name is shared with the clients through `shared-test-fixtures/share-token-header/header.json`. */
object ShareTokenDirective extends Directives {

  val HeaderName: String = "X-Share-Token"

  val shareToken: Directive1[Option[String]] =
    optionalHeaderValueByName(HeaderName).flatMap { header =>
      header.map(_.trim).filter(_.nonEmpty) match {
        case some @ Some(_) => provide(some)
        case None           => parameter("token".optional)
      }
    }
}
