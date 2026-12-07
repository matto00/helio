package com.helio.services.assistant

import org.apache.pekko.http.scaladsl.model.Uri

import java.net.{IDN, Inet6Address, InetAddress}
import scala.util.Try

/** HEL-1862 design D6: the identity the `test_connection` gate compares, (canonical host, effective port), by equality
 *  only: never a suffix or substring match. No function here resolves a name. */
final case class HostKey(host: String, port: Int) {
  /** `host:port` for a refusal message; an IPv6 literal is bracketed. */
  def display: String = if (host.contains(':')) s"[$host]:$port" else s"$host:$port"
}

object HostKey {

  private val Ipv4Pattern  = """^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""".r
  private val Ipv6Chars    = """^[0-9A-Fa-f:]+$""".r
  private val AsciiHost    = """^[A-Za-z0-9.\-]+$""".r
  private val Ldh          = """^[a-z0-9]([a-z0-9\-]*[a-z0-9])?$""".r
  private val MaxHostChars = 253

  /** The canonical host of a typed or saved host string, or `None` when it is not a DNS name of LDH labels, an IPv4
   *  dotted-quad or an IPv6 literal (bracketed or bare, no zone id). One trailing dot is dropped; an internationalised
   *  name becomes its punycode form (STD3 rules). */
  def canonical(raw: String): Option[String] =
    if (raw.startsWith("[") && raw.endsWith("]")) ipv6(raw.substring(1, raw.length - 1))
    else if (raw.contains(':')) ipv6(raw)
    else {
      val trimmed = if (raw.endsWith(".")) raw.dropRight(1) else raw
      if (trimmed.isEmpty) None
      else
        trimmed match {
          case Ipv4Pattern(a, b, c, d) =>
            val octets = Seq(a, b, c, d).map(_.toInt)
            if (octets.forall(_ <= 255)) Some(octets.mkString(".")) else None
          case _ => dnsName(trimmed)
        }
    }

  /** A SQL host exactly as `SqlConnectorDriver.buildJdbcUrl` will interpolate it: ASCII LDH name (one optional trailing
   *  dot), IPv4 dotted-quad or a BRACKETED IPv6 literal. Every other form (a `:`, `,`, `/`, `?`, `@`, `=`, `(`, `%`,
   *  whitespace, control or non-ASCII character, or a bare IPv6 literal) is refused before it can reshape the URL. */
  def sqlHost(raw: String): Option[String] =
    if (raw.startsWith("[") && raw.endsWith("]") && raw.length > 2 && Ipv6Chars.pattern.matcher(raw.substring(1, raw.length - 1)).matches()) canonical(raw)
    else if (AsciiHost.pattern.matcher(raw).matches()) canonical(raw)
    else None

  /** The key of a REST url exactly as the outbound request is built: parsed with the same `Uri` constructor. `None`
   *  for a parse failure, a relative url, a scheme other than http/https, an empty host, userinfo, a `%` in the raw
   *  authority or a non-ASCII host. */
  def fromRestUrl(url: String): Option[HostKey] =
    Try(Uri(url)).toOption.filter(u => u.isAbsolute && (u.scheme == "http" || u.scheme == "https")).flatMap { uri =>
      val authority = uri.authority
      val rawAuthority = """^[A-Za-z][A-Za-z0-9+.\-]*://([^/?#]*)""".r.findFirstMatchIn(url).map(_.group(1)).getOrElse("")
      val address = authority.host.address
      val ok = authority.userinfo.isEmpty && !rawAuthority.contains('%') && address.nonEmpty && address.forall(_ < 128)
      if (ok) canonical(address).map(h => HostKey(h, uri.effectivePort)) else None
    }

  private def dnsName(host: String): Option[String] =
    Try(IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)).toOption.map(_.toLowerCase).filter { ascii =>
      ascii.length <= MaxHostChars && ascii.split("\\.", -1).forall(l => l.length >= 1 && l.length <= 63 && Ldh.pattern.matcher(l).matches())
    }

  /** Literal-only IPv6 normalisation (compressed, lower-case, unbracketed). The text is first restricted to hex digits
   *  and colons, so `InetAddress.getByName` parses a literal and never consults the resolver. */
  private def ipv6(text: String): Option[String] =
    if (text.isEmpty || !Ipv6Chars.pattern.matcher(text).matches()) None
    else
      Try(InetAddress.getByName(text)).toOption.collect { case a: Inet6Address => a }.map { a =>
        val bytes  = a.getAddress
        val groups = (0 until 8).map(i => ((bytes(2 * i) & 0xff) << 8) | (bytes(2 * i + 1) & 0xff))
        compress(groups)
      }

  private def compress(groups: Seq[Int]): String = {
    val runs = Iterator.range(0, 8).filter(groups(_) == 0).foldLeft(Vector.empty[(Int, Int)]) {
      case (acc, i) if acc.nonEmpty && acc.last._1 + acc.last._2 == i => acc.init :+ ((acc.last._1, acc.last._2 + 1))
      case (acc, i)                                                   => acc :+ ((i, 1))
    }
    val best = runs.filter(_._2 >= 2).sortBy(r => (-r._2, r._1)).headOption
    best match {
      case None => groups.map(_.toHexString).mkString(":")
      case Some((start, len)) =>
        groups.take(start).map(_.toHexString).mkString(":") + "::" + groups.drop(start + len).map(_.toHexString).mkString(":")
    }
  }
}
