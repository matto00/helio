package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.Uri

import scala.util.Try

/** Where a stored secret (or what it buys) is sent: the origin of a URL. */
object SecretDestination {

  private val DefaultPorts = Map("http" -> 80, "https" -> 443)

  /** True only when both parse with a host and share scheme, host and effective port. An address that cannot be parsed is never the same origin. */
  def sameOrigin(stored: String, next: String): Boolean =
    origin(stored).exists(origin(next).contains)

  /** `scheme://host[:port]`, without any user info, path or query; `None` for an address that does not parse. */
  def printableOrigin(url: String): Option[String] =
    parsed(url).map { u =>
      val port = if (u.authority.port == 0 || DefaultPorts.get(u.scheme.toLowerCase).contains(u.authority.port)) "" else s":${u.authority.port}"
      s"${u.scheme.toLowerCase}://${u.authority.host.toString.toLowerCase}$port"
    }

  /** [[printableOrigin]] for a message. An address that does not parse is never echoed. */
  def describe(url: String): String = printableOrigin(url).getOrElse("its current address")

  private def origin(url: String): Option[(String, String, Int)] =
    parsed(url).map(u => (u.scheme.toLowerCase, u.authority.host.address.toLowerCase, u.effectivePort))

  private def parsed(url: String): Option[Uri] =
    Try(Uri(url)).toOption.filter(u => u.isAbsolute && !u.authority.host.isEmpty)
}
