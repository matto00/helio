package com.helio.services.security

import spray.json._

import java.net.URI
import scala.util.Try

/** The sanitized form of one violation report: every field is from a fixed set or a rebuilt origin (HEL-1859 D9). */
final case class CspReportLine(
    directive: String,
    blocked: String,
    route: String,
    disposition: String,
    likelySource: String
)

/** HEL-1859 D9: the only thing between a browser's untrusted report and a log line. Nothing of the report is copied through:
 *  a value is looked up in a fixed set, or an origin is REBUILT from the parsed URL (scheme, host, port; no user info, path,
 *  query or fragment). `document-uri`, `referrer`, `script-sample`, `original-policy` and `source-file` are never logged
 *  (`source-file` and `blocked-uri` only decide `likelySource`), and no parse error text escapes. */
object CspReportSanitizer {

  private val Other = CspRoutePatterns.Other

  private val KnownDirectives: Set[String] = Set(
    "default-src", "script-src", "script-src-elem", "script-src-attr", "style-src", "style-src-elem", "style-src-attr",
    "img-src", "font-src", "connect-src", "media-src", "object-src", "child-src", "frame-src", "worker-src",
    "manifest-src", "base-uri", "form-action", "frame-ancestors", "prefetch-src", "navigate-to", "plugin-types",
    "sandbox", "require-trusted-types-for", "trusted-types", "upgrade-insecure-requests", "fenced-frame-src"
  )
  private val BlockedKeywords: Set[String] =
    Set("inline", "eval", "wasm-eval", "self", "data", "blob", "mediastream", "filesystem", "trusted-types-policy", "trusted-types-sink", "url")
  private val ExtensionSchemes: Set[String] = Set("chrome-extension", "moz-extension", "safari-web-extension", "safari-extension")
  private val WebSchemes: Set[String]        = Set("http", "https", "ws", "wss")
  private val ReportFields: Set[String]      = Set("effective-directive", "violated-directive", "blocked-uri", "document-uri")
  private val HostPattern                    = "^[a-z0-9.-]+$".r
  private val Ipv6Pattern                    = "^\\[[0-9a-f:.]+\\]$".r
  private val MaxHostLength                  = 253

  /** `None` when the body is not a report; otherwise the sanitized line. */
  def sanitize(body: String): Option[CspReportLine] =
    Try(JsonParser(body)).toOption.collect { case JsObject(top) => top }.flatMap(_.get("csp-report")).collect { case JsObject(r) => r }.flatMap {
      report =>
        def str(key: String): Option[String] = report.get(key).collect { case JsString(v) => v }
        if (!report.keySet.exists(ReportFields.contains)) None
        else
          Some(
            CspReportLine(
              directive = directive(str("effective-directive"), str("violated-directive")),
              blocked = str("blocked-uri").map(blocked).getOrElse(Other),
              route = str("document-uri").flatMap(path).map(CspRoutePatterns.matchPath).getOrElse(Other),
              disposition = str("disposition").map(_.toLowerCase).filter(Set("report", "enforce")).getOrElse(Other),
              likelySource =
                if (str("blocked-uri").exists(isExtension) || str("source-file").exists(isExtension)) "extension" else "page"
            )
          )
    }

  private def directive(effective: Option[String], violated: Option[String]): String =
    effective
      .orElse(violated.flatMap(_.trim.split("\\s+").headOption))
      .map(_.toLowerCase)
      .filter(KnownDirectives.contains)
      .getOrElse(Other)

  private def scheme(raw: String): Option[String] = {
    val lower = raw.trim.toLowerCase
    val s     = lower.takeWhile(c => c != ':' && c != '/')
    if (s.nonEmpty && (lower == s || lower.startsWith(s + ":"))) Some(s) else None
  }

  private def isExtension(raw: String): Boolean = scheme(raw).exists(ExtensionSchemes.contains)

  private def path(documentUri: String): Option[String] =
    Try(new URI(documentUri.trim)).toOption.flatMap(u => Option(u.getRawPath))

  private def blocked(raw: String): String = {
    val lower = raw.trim.toLowerCase
    scheme(raw) match {
      case _ if BlockedKeywords.contains(lower) => lower
      case Some(s) if ExtensionSchemes.contains(s) => s
      case Some("data")                          => "data"
      case Some("blob")                          => "blob"
      case Some(s) if WebSchemes.contains(s)     => origin(raw.trim, s)
      case _                                     => Other
    }
  }

  private def origin(url: String, scheme: String): String =
    Try(new URI(url)).toOption
      .flatMap(u => Option(u.getHost).map(_.toLowerCase).map(host => (host, u.getPort)))
      .filter { case (host, _) => host.length <= MaxHostLength && (HostPattern.matches(host) || Ipv6Pattern.matches(host)) }
      .map { case (host, port) => s"$scheme://$host${if (port >= 0) s":$port" else ""}" }
      .getOrElse(Other)
}
