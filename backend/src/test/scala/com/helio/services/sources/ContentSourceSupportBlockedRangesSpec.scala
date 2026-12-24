package com.helio.services.sources

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{Inet4Address, InetAddress}

/** HEL-1873: both edges of every special-use range the egress guard refuses, as address literals only, so nothing is resolved
 *  and no socket is opened. One test per range, so dropping or re-sizing a range turns its own test red. */
class ContentSourceSupportBlockedRangesSpec extends AnyWordSpec with Matchers {

  private def check(literal: String, blocked: Boolean): Unit =
    withClue(s"isBlockedAddress($literal): ") {
      ContentSourceSupport.isBlockedAddress(InetAddress.getByName(literal)) shouldBe blocked
    }

  private def refused(literals: String*): Unit = literals.foreach(check(_, blocked = true))
  private def allowed(literals: String*): Unit = literals.foreach(check(_, blocked = false))

  "ContentSourceSupport.isBlockedAddress" should {

    "refuse all of 0.0.0.0/8 (no address below it)" in {
      refused("0.0.0.0", "0.0.0.1", "0.255.255.255")
      allowed("1.0.0.0")
    }

    "refuse all of 100.64.0.0/10" in {
      allowed("100.63.255.255")
      refused("100.64.0.0", "100.127.255.255")
      allowed("100.128.0.0")
    }

    "refuse all of 192.0.0.0/24" in {
      allowed("191.255.255.255")
      refused("192.0.0.0", "192.0.0.255")
      allowed("192.0.1.0")
    }

    "refuse all of 198.18.0.0/15" in {
      allowed("198.17.255.255")
      refused("198.18.0.0", "198.19.255.255")
      allowed("198.20.0.0")
    }

    // The neighbour below is multicast, refused on its own account, and nothing lies above.
    "refuse all of 240.0.0.0/4, broadcast included (no allowed address on either side)" in {
      refused("240.0.0.0", "255.255.255.255")
    }

    "refuse all of ::/96, IPv4-compatible (no address below it)" in {
      refused("::", "::169.254.169.254", "::ffff:ffff")
      allowed("::1:0:0")
    }

    "refuse all of ::ffff:0:0:0/96, IPv4-translated" in {
      allowed("::fffe:ffff:ffff:ffff")
      refused("::ffff:0:0:0", "::ffff:0:a9fe:a9fe", "::ffff:0:ffff:ffff")
      allowed("::ffff:1:0:0")
    }

    "refuse all of 64:ff9b::/96, NAT64" in {
      allowed("64:ff9a:ffff:ffff:ffff:ffff:ffff:ffff")
      refused("64:ff9b::", "64:ff9b::a9fe:a9fe", "64:ff9b::ffff:ffff")
      allowed("64:ff9b::1:0:0")
    }

    "refuse all of 64:ff9b:1::/48, local-use NAT64" in {
      allowed("64:ff9b:0:ffff:ffff:ffff:ffff:ffff")
      refused("64:ff9b:1::", "64:ff9b:1:ffff:ffff:ffff:ffff:ffff")
      allowed("64:ff9b:2::")
    }

    "refuse all of 2001::/32, Teredo" in {
      allowed("2000:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
      refused("2001::", "2001:0:ffff:ffff:ffff:ffff:ffff:ffff")
      allowed("2001:1::")
    }

    "refuse all of 2002::/16, 6to4" in {
      allowed("2001:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
      refused("2002::", "2002:a9fe:a9fe::1", "2002:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
      allowed("2003::")
    }

    // The JDK hands the guard an Inet4Address for the mapped form, so the IPv4 ranges judge it and no IPv6 row is needed.
    "judge an IPv4-mapped IPv6 address by the IPv4 ranges" in {
      InetAddress.getByName("::ffff:100.64.0.1") shouldBe an[Inet4Address]
      refused("::ffff:100.64.0.1", "::ffff:0.0.0.1")
      allowed("::ffff:100.128.0.0")
    }

    "keep allowing the documentation ranges" in {
      allowed("192.0.2.1", "198.51.100.1", "203.0.113.1", "2001:db8::1")
    }
  }
}
