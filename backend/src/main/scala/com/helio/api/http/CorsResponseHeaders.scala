package com.helio.api.http

import org.apache.pekko.http.cors.scaladsl.model.HttpOriginMatcher
import org.apache.pekko.http.cors.scaladsl.settings.CorsSettings
import org.apache.pekko.http.scaladsl.model.headers._
import org.apache.pekko.http.scaladsl.model.{HttpHeader, HttpRequest}

/** HEL-2038: the CORS headers `cors(settings)` puts on an ordinary (non-preflight) response, for a response that is built
 *  OUTSIDE that directive. Pekko's request-timeout handler runs in the server layer, so a response it produces never passes
 *  through `cors(...)`, and a browser then reports a bare "Network Error" for it. `cors()` itself is the authority (its own
 *  header builder is private to the library); `ConverseRequestTimeoutSpec` compares this helper's output against a real
 *  200 response of the same tree for one Origin, so the two cannot drift unnoticed.
 *
 *  Mirrors `CorsDirectives.cors` case 2 ("simple/actual CORS request"): an `Origin` header, no
 *  `Access-Control-Request-Method`, and an origin the settings allow. Anything else gets no CORS header, exactly as the
 *  tree answers (a preflight is never routed here; a disallowed origin is rejected by the tree itself). */
object CorsResponseHeaders {

  def forRequest(settings: CorsSettings, request: HttpRequest): List[HttpHeader] =
    request.header[Origin].map(_.origins.toSeq) match {
      case Some(origins)
          if request.header[`Access-Control-Request-Method`].isEmpty &&
            (settings.allowedOrigins == HttpOriginMatcher.* || origins.exists(settings.allowedOrigins.matches)) =>
        val allowOrigin: HttpHeader =
          if (settings.allowedOrigins == HttpOriginMatcher.* && !settings.allowCredentials) `Access-Control-Allow-Origin`.*
          else `Access-Control-Allow-Origin`.forRange(HttpOriginRange.Default(origins))
        val expose: Option[HttpHeader] =
          if (settings.exposedHeaders.nonEmpty) Some(`Access-Control-Expose-Headers`(settings.exposedHeaders)) else None
        val credentials: Option[HttpHeader] =
          if (settings.allowCredentials) Some(`Access-Control-Allow-Credentials`(true)) else None
        allowOrigin :: (expose.toList ++ credentials.toList)
      case _ => Nil
    }
}
