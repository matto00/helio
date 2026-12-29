package com.helio.infrastructure.email

import org.slf4j.LoggerFactory

import java.net.URI
import scala.util.Try

/** HEL-1715: the public frontend origin that emailed links are built from (`HELIO_APP_URL`). Nothing is ever derived from a
 *  request, so a forged `Host` cannot redirect a link. No default: a missing value must never produce a localhost link.
 *  Accepts an absolute `https` origin (`http` only for localhost), with no path, query, fragment or user info. */
final case class AppOrigin private (value: String) {
  def url(path: String, fragment: Option[String] = None): String =
    value + path + fragment.fold("")("#" + _)
}

object AppOrigin {
  private val EnvVar = "HELIO_APP_URL"
  private val log    = LoggerFactory.getLogger(getClass)

  /** HEL-2275: `variable` names the setting in a refusal; the API's public origin (`HELIO_API_URL`) is parsed by these rules too. */
  def parse(raw: String, variable: String = EnvVar): Either[String, AppOrigin] = {
    val trimmed = raw.trim
    Try(new URI(trimmed)).toOption match {
      case None => Left(s"$variable is not a valid URL")
      case Some(u) =>
        val scheme    = Option(u.getScheme).map(_.toLowerCase)
        val host      = Option(u.getHost)
        val localhost = host.exists(h => h == "localhost" || h == "127.0.0.1")
        val path      = Option(u.getRawPath).getOrElse("")
        val bare      = (path.isEmpty || path == "/") && u.getRawQuery == null && u.getRawFragment == null && u.getRawUserInfo == null
        if (host.isEmpty || !bare) Left(s"$variable must be an origin: scheme and host only")
        else if (scheme.contains("https") || (scheme.contains("http") && localhost)) {
          val port = if (u.getPort >= 0) s":${u.getPort}" else ""
          Right(AppOrigin(s"${scheme.get}://${host.get.toLowerCase}$port"))
        } else Left(s"$variable must be https (http is allowed only for localhost)")
    }
  }

  /** Reads `HELIO_APP_URL`; a missing or invalid value logs one WARN naming the variable (verification and welcome email are then off). */
  def fromEnv(): Option[AppOrigin] = fromValue(sys.env.get(EnvVar))

  private[email] def fromValue(value: Option[String]): Option[AppOrigin] =
    value.map(_.trim).filter(_.nonEmpty) match {
      case None =>
        log.warn(s"$EnvVar is not set: verification, welcome and password reset email are unavailable")
        None
      case Some(raw) =>
        parse(raw) match {
          case Right(o)     => Some(o)
          case Left(reason) => log.warn(s"Verification, welcome and password reset email are unavailable: $reason"); None
        }
    }
}
