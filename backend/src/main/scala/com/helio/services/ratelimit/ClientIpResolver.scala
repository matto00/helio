package com.helio.services.ratelimit

import com.google.common.net.InetAddresses

import java.net.InetAddress

/** The key an address is limited under: its own bucket, plus an optional wider one (the /48 of an IPv6 address). */
final case class IpKey(primary: String, wide: Option[String])

sealed trait IpResolution

object IpResolution {
  final case class Resolved(key: IpKey) extends IpResolution

  /** `fault` is true when OUR configuration is wrong (too few entries, an unusable trusted entry); `reason` is a fixed label. */
  final case class Unresolved(reason: String, fault: Boolean) extends IpResolution
}

/** Which client a request belongs to (HEL-837 D2, D3). Pure: raw header text and the TCP peer in, a key or a reason out.
 *  Literal parsing is Guava's `InetAddresses`, which never resolves a name; `InetAddress.getByName` is never called on
 *  header text. */
object ClientIpResolver {

  /** Number of `X-Forwarded-For` entries over all header lines, a trailing empty entry included. */
  def chainLength(xffLines: Seq[String]): Int = entriesOf(xffLines).size

  def resolve(source: ClientIpSource, xffLines: Seq[String], peer: Option[InetAddress]): IpResolution =
    source match {
      case ClientIpSource.Disabled           => IpResolution.Unresolved("disabled", fault = false)
      case ClientIpSource.Peer               => fromPeer(peer)
      case ClientIpSource.Forwarded(hops)    => fromChain(hops, entriesOf(xffLines))
    }

  private def entriesOf(xffLines: Seq[String]): Vector[String] =
    xffLines.flatMap(_.split(",", -1).toSeq).map(_.trim).toVector

  private def fromPeer(peer: Option[InetAddress]): IpResolution =
    peer match {
      case None => IpResolution.Unresolved("no_peer", fault = false)
      case Some(address) =>
        val bytes = normalised(address.getAddress)
        if (isPublic(bytes)) IpResolution.Resolved(keyOf(bytes)) else IpResolution.Unresolved("non_public", fault = false)
    }

  /** The Nth entry from the end; fewer entries than N is a fault, never the caller's own entry. */
  private def fromChain(hops: Int, entries: Vector[String]): IpResolution =
    if (hops > entries.size) IpResolution.Unresolved("too_short", fault = true)
    else parse(entries(entries.size - hops)) match {
      case Left(reason) => IpResolution.Unresolved(reason, fault = true)
      case Right(bytes) =>
        if (isPublic(bytes)) IpResolution.Resolved(keyOf(bytes)) else IpResolution.Unresolved("non_public", fault = true)
    }

  /** Strips a port and brackets, then reads an IP literal; the address bytes (IPv4-mapped IPv6 as 4 bytes) or a reason. */
  private def parse(entry: String): Either[String, Array[Byte]] =
    if (entry.isEmpty) Left("empty")
    else if (entry.contains('%')) Left("zone")
    else hostPart(entry).flatMap { host =>
      if (InetAddresses.isInetAddress(host)) Right(normalised(InetAddresses.forString(host).getAddress))
      else Left("not_literal")
    }

  private val PortPattern = "[0-9]{1,5}".r

  private def hostPart(entry: String): Either[String, String] =
    if (entry.startsWith("[")) {
      val close = entry.indexOf(']')
      if (close < 0) Left("not_literal")
      else {
        val rest = entry.substring(close + 1)
        if (rest.isEmpty || (rest.startsWith(":") && PortPattern.matches(rest.drop(1)))) Right(entry.substring(1, close))
        else Left("not_literal")
      }
    } else if (entry.count(_ == ':') == 1) {
      val Array(host, port) = entry.split(":", -1)
      if (PortPattern.matches(port)) Right(host) else Left("not_literal")
    } else Right(entry)

  /** An IPv4-mapped IPv6 address is its IPv4 address. */
  private def normalised(bytes: Array[Byte]): Array[Byte] =
    if (bytes.length == 16 && bytes.take(10).forall(_ == 0) && bytes(10) == -1 && bytes(11) == -1) bytes.drop(12) else bytes

  private def unsigned(b: Byte): Int = b & 0xff

  private def isPublic(bytes: Array[Byte]): Boolean =
    if (bytes.length == 4) {
      val (a, b) = (unsigned(bytes(0)), unsigned(bytes(1)))
      !(a == 0 || a == 10 || a == 127 || a >= 224 ||
        (a == 100 && (b & 0xc0) == 64) || (a == 169 && b == 254) || (a == 172 && (b & 0xf0) == 16) || (a == 192 && b == 168))
    } else {
      val (a, b) = (unsigned(bytes(0)), unsigned(bytes(1)))
      val unspecifiedOrLoopback = bytes.take(15).forall(_ == 0) && unsigned(bytes(15)) <= 1
      !(unspecifiedOrLoopback || (a & 0xfe) == 0xfc || (a == 0xfe && (b & 0xc0) == 0x80) || a == 0xff)
    }

  private def hex(bytes: Array[Byte]): String = bytes.map(b => f"${unsigned(b)}%02x").mkString

  /** IPv4 under its own address; IPv6 under its /64, with its /48 as the wider budget. */
  private def keyOf(bytes: Array[Byte]): IpKey =
    if (bytes.length == 4) IpKey(s"4:${bytes.map(unsigned).mkString(".")}", None)
    else IpKey(s"6:${hex(bytes.take(8))}", Some(s"6/48:${hex(bytes.take(6))}"))
}
