package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.{AttributeKey, HttpRequest}

/** HEL-504 D9: an `oauth2` Connector's request carries its access token as an attribute, so the one place that builds an upstream error text
 *  (the issuer, where the request is known) can replace it with `[redacted]`. A request without the attribute (every other connector) leaves
 *  its error text byte-identical. The attribute is never sent: it lives on the in-memory request only. */
private[connectors] object RestTokenRedaction {

  private val Redacted = "[redacted]"

  /** The shortest tail of the text that is taken for the start of a token cut off by the body-prefix limit. */
  private val MinPartial = 8

  val Key: AttributeKey[String] = AttributeKey[String]("helio-redact-token")

  def attach(request: HttpRequest, token: String): HttpRequest =
    if (token.isEmpty) request else request.addAttribute(Key, token)

  /** Replaces every occurrence of the request's token in `text`, and a leading part of it left at the very end by a cut-off body. */
  def scrub(request: HttpRequest, text: String): String =
    request.attribute(Key).filter(_.nonEmpty).fold(text)(token => dropPartialTail(text.replace(token, Redacted), token))

  private def dropPartialTail(text: String, token: String): String =
    (token.length - 1 to MinPartial by -1).iterator
      .map(token.take)
      .collectFirst { case partial if text.endsWith(partial) => text.stripSuffix(partial) + Redacted }
      .getOrElse(text)
}
