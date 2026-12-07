package com.helio.services.assistant

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1862 design D6: the canonical host key. Equality only, no name resolution. */
class HostKeySpec extends AnyWordSpec with Matchers {

  "HostKey.canonical" should {

    "lower-case and strip exactly one trailing dot" in {
      HostKey.canonical("API.Example.COM.") shouldBe Some("api.example.com")
      HostKey.canonical("api.example.com..") shouldBe None
      HostKey.canonical(".") shouldBe None
      HostKey.canonical("") shouldBe None
    }

    "convert an internationalised name to punycode under STD3 rules" in {
      HostKey.canonical("Bücher.example") shouldBe Some("xn--bcher-kva.example")
      HostKey.canonical("xn--bcher-kva.example.") shouldBe Some("xn--bcher-kva.example")
    }

    "pin the IDNA2003 deviation for faß.de (maps to fass.de)" in {
      HostKey.canonical("faß.de") shouldBe Some("fass.de")
    }

    "accept IPv4 dotted quads as typed" in {
      HostKey.canonical("203.0.113.7") shouldBe Some("203.0.113.7")
      HostKey.canonical("999.0.113.7") shouldBe None
    }

    "normalise bracketed, bare, compressed and uncompressed IPv6 to one unbracketed compressed form" in {
      val expected = Some("2001:db8::1")
      HostKey.canonical("[2001:db8::1]") shouldBe expected
      HostKey.canonical("2001:db8::1") shouldBe expected
      HostKey.canonical("[2001:0db8:0:0:0:0:0:1]") shouldBe expected
      HostKey.canonical("[2001:DB8::1]") shouldBe expected
    }

    "refuse an IPv6 literal with a zone id" in {
      HostKey.canonical("[fe80::1%eth0]") shouldBe None
      HostKey.canonical("fe80::1%25eth0") shouldBe None
    }

    "refuse names that break the LDH rule" in {
      HostKey.canonical("-bad.example") shouldBe None
      HostKey.canonical("bad-.example") shouldBe None
      HostKey.canonical("a_b.example") shouldBe None
      HostKey.canonical("a b.example") shouldBe None
      HostKey.canonical("a" * 64 + ".example") shouldBe None
    }

    "never treat a suffix or substring look-alike as equal" in {
      HostKey.canonical("example.com.attacker.net") should not be HostKey.canonical("example.com")
      HostKey.canonical("attackerexample.com") should not be HostKey.canonical("example.com")
      HostKey("example.com", 443) should not be HostKey("example.com.attacker.net", 443)
    }

    // No lookup is possible by construction: a DNS name goes through IDN.toASCII and regexes only, and the one
    // InetAddress.getByName call is reachable solely for text made of hex digits and colons (a literal, never resolved).
    // The resolver is not injectable without changing production code, so this pins the observable result and that a
    // name made only of hex digits and dots stays on the DNS-name path.
    "canonicalise an unresolvable name, and a hex-only name, as names" in {
      HostKey.canonical("no-such-host.invalid") shouldBe Some("no-such-host.invalid")
      HostKey.canonical("dead.beef.example") shouldBe Some("dead.beef.example")
    }
  }

  "HostKey.sqlHost" should {

    "admit LDH names, IPv4 and bracketed IPv6 only" in {
      HostKey.sqlHost("db.example.com") shouldBe Some("db.example.com")
      HostKey.sqlHost("DB.example.com.") shouldBe Some("db.example.com")
      HostKey.sqlHost("203.0.113.7") shouldBe Some("203.0.113.7")
      HostKey.sqlHost("[2001:db8::1]") shouldBe Some("2001:db8::1")
    }

    "refuse a bare IPv6 literal, a zone id and every URL-reshaping form" in {
      HostKey.sqlHost("2001:db8::1") shouldBe None
      HostKey.sqlHost("[fe80::1%eth0]") shouldBe None
      HostKey.sqlHost("db.example.com:5432,attacker.net") shouldBe None
      HostKey.sqlHost("attacker.net/db?socketFactory=x&") shouldBe None
      HostKey.sqlHost("address=(host=attacker.net)(port=3306)") shouldBe None
      HostKey.sqlHost("user@attacker.net") shouldBe None
      HostKey.sqlHost("a.example#x") shouldBe None
      HostKey.sqlHost("a%2Eexample") shouldBe None
      HostKey.sqlHost("a.example ") shouldBe None
    }

    "refuse non-ASCII hosts: full-width dot, soft hyphen, zero-width space, IDN" in {
      HostKey.sqlHost("db．example．com") shouldBe None
      HostKey.sqlHost("db­example.com") shouldBe None
      HostKey.sqlHost("db​example.com") shouldBe None
      HostKey.sqlHost("Bücher.example") shouldBe None
    }
  }
}
