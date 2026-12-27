package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.{AttributeKey, HttpRequest}

/** HEL-504 D9: a request with an OAuth token carries the values an error text must not show (the token; HEL-595: also the client secret in the
 *  forms it travels in) as an attribute, so the one place that builds an upstream error text (the issuer, where the request is known) can
 *  replace them with `[redacted]`. A request without the attribute (every other connector) leaves its error text byte-identical. The
 *  attribute is never sent: it lives on the in-memory request only. */
private[connectors] object RestTokenRedaction {

  private val Redacted = "[redacted]"

  /** What a request carries. It prints nothing of them, wherever the request or its attributes are printed. */
  final class Values(val all: Vector[String]) {
    override def toString: String = "<redacted>"
  }

  val Key: AttributeKey[Values] = AttributeKey[Values]("helio-redact-token")

  def attach(request: HttpRequest, token: String, more: Vector[String] = Vector.empty): HttpRequest = {
    val values = (token +: more).filter(_.nonEmpty).distinct.sortBy(-_.length)
    if (values.isEmpty) request else request.addAttribute(Key, new Values(values))
  }

  /** The values `request` carries, longest first. */
  def valuesOf(request: HttpRequest): Vector[String] = request.attribute(Key).fold(Vector.empty[String])(_.all)

  /** Replaces every occurrence of the request's values in `text`, in any escaped or encoded spelling, and a leading part of one left at
   *  the very end by a cut-off body ([[RedactionMatcher]]). */
  def scrub(request: HttpRequest, text: String): String =
    RedactionMatcher.replaceAll(text, valuesOf(request), Redacted)
}
