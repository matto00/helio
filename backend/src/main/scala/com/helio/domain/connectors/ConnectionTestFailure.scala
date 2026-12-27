package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCodes, Uri}
import spray.json._

import java.net.ConnectException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import javax.net.ssl.SSLException
import scala.concurrent.duration._
import scala.util.Try

/** HEL-1025: the readable message of a failed REST connection test, built where the failure is classified
 *  ([[RestRequestIssuer.issueTest]]). Pure functions only. A response body never reaches the message, except one short
 *  string message of a JSON error body, redacted of the request's own credentials, single-line, bounded and free of
 *  `<`/`>`. The raw detail goes to the operator log through [[excerpt]], never to the wire. */
object ConnectionTestFailure {

  /** A test gives up here. Below Pekko's 20 s server `request-timeout`, so the client gets a 200 with
   *  [[timeoutMessage]] rather than a 503 (asserted against the loaded config in `ConnectionTestFailureSpec`). */
  val TestDeadline: FiniteDuration = 15.seconds

  /** What the generic guard (`ConnectionTest.restUserFacing`) answers for a message it refuses to pass through. */
  val GenericMessage: String = "The connection test failed."

  private val MaxJsonMessageCodePoints = 160
  private val MaxHostCodePoints        = 100
  private val MaxExcerptCodePoints     = 200
  private val MaxCauseDepth            = 10
  private val Redacted                 = "[redacted]"
  private val MinSecretLength          = 4

  def timeoutMessage(deadline: FiniteDuration): String = {
    val span =
      if (deadline.toMillis % 1000 != 0) s"${deadline.toMillis} milliseconds"
      else if (deadline.toSeconds == 1) "1 second"
      else s"${deadline.toSeconds} seconds"
    s"The server did not respond within $span."
  }

  // ---- status ----

  /** `The server answered HTTP <code> (<reason>).` plus one hint and, for a JSON error body, its short message.
   *  `reason` is Pekko's registered phrase for the code, never the wire's own status-line text. */
  def forStatus(code: Int, contentType: String, body: String, location: Option[String], request: HttpRequest): String = {
    val answered = StatusCodes.getForKey(code).fold(s"The server answered HTTP $code.")(s => s"The server answered HTTP $code (${s.reason}).")
    val hint     = hintFor(code, location, request)
    val said     = jsonMessage(contentType, body, request).fold("")(m => s""" It said: "$m".""")
    answered + hint.fold("")(" " + _) + said
  }

  private def hintFor(code: Int, location: Option[String], request: HttpRequest): Option[String] =
    if (code >= 300 && code < 400)
      Some(redirectTarget(location, request).fold("It redirects to another address: check the base URL.")(t => s"It redirects to $t: check the base URL."))
    else if (code == 404) Some("Check the base URL and path.")
    else if (code == 401 || code == 403) Some("Check the connector's credential.")
    else if (code == 429) Some("It is limiting requests: try again later.")
    else if (code >= 500 && code < 600) Some("The server had an error: try again later.")
    else None

  private val PlainName = "(?i)[a-z0-9]([a-z0-9.-]*[a-z0-9])?".r.pattern

  /** `<scheme>://<host>` of the `Location`, only when the host is a plain DNS name or an IP literal (Pekko percent-decodes a
   *  host, so `%3Cb%3E` would otherwise yield markup), at most 100 code points, and run through redaction. */
  private def redirectTarget(location: Option[String], request: HttpRequest): Option[String] =
    location.flatMap(l => Try(Uri(l)).toOption).flatMap { uri =>
      val scheme = uri.scheme.toLowerCase
      val host   = uri.authority.host
      val text: Option[String] =
        if (host.isEmpty) None
        else if (host.isNamedHost) Some(host.address).filter(h => PlainName.matcher(h).matches())
        else if (host.isIPv4) Some(host.address)
        else if (host.isIPv6) Some(s"[${host.address}]")
        else None
      text.filter(h => (scheme == "http" || scheme == "https") && h.codePointCount(0, h.length) <= MaxHostCodePoints).map(h => s"$scheme://${redact(h, request)}")
    }

  /** The first string at `message`, `error`, `detail`, `error.message`, `errors[0].message` (in that order), when the body is a
   *  JSON object; redacted, collapsed to one line, dropped entirely if it has `<` or `>`, then capped. */
  private def jsonMessage(contentType: String, body: String, request: HttpRequest): Option[String] = {
    val trimmed = body.trim
    if (!(contentType.toLowerCase.contains("json") || trimmed.startsWith("{"))) None
    else
      Try(trimmed.parseJson).toOption.collect { case o: JsObject => o }.flatMap(firstString).flatMap { raw =>
        val line = oneLine(redact(raw, request))
        if (line.isEmpty || line.contains("<") || line.contains(">")) None else Some(capWithEllipsis(line, MaxJsonMessageCodePoints))
      }
  }

  private def firstString(o: JsObject): Option[String] = {
    def str(v: Option[JsValue]): Option[String] = v.collect { case JsString(s) => s }
    val nestedError = o.fields.get("error").collect { case e: JsObject => e }.flatMap(e => str(e.fields.get("message")))
    val firstOfErrors = o.fields.get("errors").collect { case JsArray(items) => items }.flatMap(_.headOption).collect { case e: JsObject => e }
      .flatMap(e => str(e.fields.get("message")))
    str(o.fields.get("message")).orElse(str(o.fields.get("error"))).orElse(str(o.fields.get("detail"))).orElse(nestedError).orElse(firstOfErrors)
  }

  // ---- transport ----

  /** Names the reason when the cause chain says it. The exact Pekko shapes are fixed against real servers (see
   *  `ConnectionTestFailureWireSpec`): a refused connect is a `StreamTcpException` over a `ConnectException` "Connection
   *  refused"; a connect timeout is a `ConnectException` "Connect timeout of ... expired" (pekko-actor
   *  `TcpOutgoingConnection.connectTimeoutExpired`); a TLS failure is an `SSLException`. */
  def forException(e: Throwable): String = {
    val chain = causeChain(e)
    val texts = chain.map(t => Option(t.getMessage).getOrElse("").toLowerCase)
    if (chain.exists(_.isInstanceOf[SSLException])) "The TLS handshake with the server failed, or its certificate could not be verified."
    else if (texts.exists(_.contains("connection refused"))) "The server refused the connection."
    else if (texts.exists(_.contains("connect timeout"))) "The server did not accept the connection in time."
    else if (chain.exists(_.isInstanceOf[ConnectException]) || texts.exists(_.contains("tcp command [connect"))) "Could not connect to the server."
    else "The request could not be completed."
  }

  private def causeChain(e: Throwable): Vector[Throwable] =
    Iterator.iterate[Throwable](e)(_.getCause).takeWhile(_ != null).take(MaxCauseDepth).toVector

  // ---- redaction and the log excerpt ----

  /** Every request header value (whole, and each whitespace part), the decoded user:password of a `Basic` value and its password,
   *  every query value decoded and raw, and the URI user-info; each of at least 4 characters. */
  private def secretsOf(request: HttpRequest): Vector[String] = {
    val headerValues = request.headers.map(_.value)
    val parts        = headerValues.flatMap(_.split("\\s+").toSeq)
    val basic = headerValues.flatMap { v =>
      val bits = v.trim.split("\\s+")
      if (bits.length == 2 && bits(0).equalsIgnoreCase("basic"))
        Try(new String(Base64.getDecoder.decode(bits(1)), UTF_8)).toOption.toSeq.flatMap(up => Seq(up, up.drop(up.indexOf(':') + 1)))
      else Nil
    }
    val queryDecoded = Try(request.uri.query().map(_._2).toVector).getOrElse(Vector.empty)
    val queryRaw = request.uri.rawQueryString.toVector.flatMap(_.split("&").toVector).flatMap { pair =>
      val i = pair.indexOf('=')
      if (i >= 0) Vector(pair.substring(i + 1)) else Vector.empty
    }
    val userInfo = request.uri.authority.userinfo match {
      case "" => Vector.empty
      case u  => Vector(u, u.drop(u.indexOf(':') + 1))
    }
    (headerValues ++ parts ++ basic ++ queryDecoded ++ queryRaw ++ userInfo).filter(_.length >= MinSecretLength).distinct.sortBy(-_.length).toVector
  }

  /** Replaces every secret of `request` in `text` with `[redacted]`, longest first. For an OAuth request (HEL-595) the protected values are
   *  also found however they are escaped, together with the literal secrets, so that a header echoed whole stays one `[redacted]`. */
  def redact(text: String, request: HttpRequest): String = {
    val protectedValues = RestTokenRedaction.valuesOf(request)
    if (protectedValues.isEmpty) secretsOf(request).foldLeft(text)((acc, s) => acc.replace(s, Redacted))
    else {
      val spans = RedactionMatcher.spans(text, protectedValues) ++ RedactionMatcher.literalSpans(text, secretsOf(request))
      RedactionMatcher.replace(text, spans, Redacted)
    }
  }

  /** The operator's view of a body prefix: redacted, markup removed, whitespace collapsed, at most 200 code points. `cut` says the
   *  prefix ended mid-body, so its last (possibly partial) token is dropped before redaction (a secret half-inside could not match). */
  def excerpt(prefix: String, cut: Boolean, request: HttpRequest): String = {
    val whole = if (cut) prefix.replaceAll("\\S+$", "") else prefix
    capWithEllipsis(oneLine(stripMarkup(redact(whole, request))), MaxExcerptCodePoints)
  }

  /** Excerpt of an already-built message with no request in hand (the service-layer guard). */
  def excerptOf(text: String): String = capWithEllipsis(oneLine(stripMarkup(text)), MaxExcerptCodePoints)

  private def stripMarkup(s: String): String = s.replaceAll("<[^>]*>?", " ").replace("<", " ").replace(">", " ")

  private def oneLine(s: String): String = s.replaceAll("[\\p{Cntrl}\\s]+", " ").trim

  private def capWithEllipsis(s: String, max: Int): String =
    if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max)) + "…"
}
