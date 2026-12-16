package com.helio.services.ratelimit

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress

/** HEL-837 D2 rows T1-T7: which address a request is limited under, from the raw header text. */
class ClientIpResolverSpec extends AnyWordSpec with Matchers {

  private val One = ClientIpSource.Forwarded(1)
  private val Two = ClientIpSource.Forwarded(2)

  private def resolve(lines: String*): IpResolution = ClientIpResolver.resolve(One, lines, None)
  private def resolved(r: IpResolution): IpKey = r match {
    case IpResolution.Resolved(key) => key
    case other                      => fail(s"expected a key, got $other")
  }

  "T1 caller-supplied entries" should {
    "not change the key while the trusted entry stays the same" in {
      val keys = Seq("1.1.1.1, 203.0.113.7", "2.2.2.2, 3.3.3.3, 203.0.113.7", "203.0.113.7").map(l => resolve(l))
      keys.distinct should have size 1
      resolved(keys.head) shouldBe resolved(resolve("9.9.9.9, 203.0.113.7"))
    }
    "give another key for another trusted entry" in {
      resolve("203.0.113.7") should not be resolve("203.0.113.8")
    }
  }

  "T2 several header lines" should {
    "be joined in order, so the last line holds the trusted entry" in {
      resolve("9.9.9.9", "203.0.113.7") shouldBe resolve("203.0.113.7")
      resolve("9.9.9.9, 8.8.8.8", "203.0.113.7") shouldBe resolve("203.0.113.7")
    }
    "count entries across lines for N = 2" in {
      ClientIpResolver.resolve(Two, Seq("203.0.113.7", "198.51.100.1"), None) shouldBe
        ClientIpResolver.resolve(Two, Seq("203.0.113.7, 198.51.100.1"), None)
      ClientIpResolver.chainLength(Seq("1.1.1.1, 2.2.2.2", "3.3.3.3")) shouldBe 3
    }
  }

  "T3 a malformed caller entry" should {
    "not hide the trusted entry" in {
      resolve("not an address!!, 203.0.113.7") shouldBe resolve("203.0.113.7")
      resolve("<script>, ;;;, 203.0.113.7") shouldBe resolve("203.0.113.7")
    }
  }

  "T4 ports and brackets" should {
    "not create new keys" in {
      resolve("203.0.113.7:4000") shouldBe resolve("203.0.113.7")
      resolve("203.0.113.7:5000") shouldBe resolve("203.0.113.7")
      resolve("[2001:db8::1]:80") shouldBe resolve("2001:db8::1")
      resolve("[2001:db8::1]") shouldBe resolve("2001:db8::1")
    }
    "reject a bracket or port that is not well formed" in {
      for (bad <- Seq("[2001:db8::1", "203.0.113.7:", "203.0.113.7:abc", "[2001:db8::1]x", "[2001:db8::1]:")) {
        withClue(bad) { resolve(bad) shouldBe a[IpResolution.Unresolved] }
      }
    }
  }

  "T5 IPv6 and mapped addresses" should {
    "share the primary key inside one /64 and keep two /64s apart" in {
      val a = resolved(resolve("2001:db8:1:2::1"))
      val b = resolved(resolve("2001:db8:1:2:ffff:ffff:ffff:ffff"))
      val c = resolved(resolve("2001:db8:1:3::1"))
      a.primary shouldBe b.primary
      a.primary should not be c.primary
    }
    "share the wide key inside one /48 only" in {
      val a = resolved(resolve("2001:db8:1:2::1"))
      val c = resolved(resolve("2001:db8:1:3::1"))
      val d = resolved(resolve("2001:db8:2:2::1"))
      a.wide shouldBe defined
      a.wide shouldBe c.wide
      a.wide should not be d.wide
    }
    "treat an IPv4-mapped IPv6 address as its IPv4 address, which has no wide key" in {
      resolve("::ffff:203.0.113.7") shouldBe resolve("203.0.113.7")
      resolved(resolve("203.0.113.7")).wide shouldBe None
    }
  }

  "T6 fewer entries than configured" should {
    "be unresolved with a fault, never the caller's entry" in {
      ClientIpResolver.resolve(Two, Seq("203.0.113.7"), None) shouldBe IpResolution.Unresolved("too_short", fault = true)
      ClientIpResolver.resolve(Two, Seq("1.1.1.1"), None) shouldBe IpResolution.Unresolved("too_short", fault = true)
      ClientIpResolver.resolve(Two, Nil, None) shouldBe IpResolution.Unresolved("too_short", fault = true)
      ClientIpResolver.resolve(One, Nil, None) shouldBe IpResolution.Unresolved("too_short", fault = true)
    }
  }

  "T7 an unusable trusted entry" should {
    val unusable = Seq(
      "" -> "empty",
      "unknown" -> "not_literal",
      "example.com" -> "not_literal",
      "999.1.1.1" -> "not_literal",
      "fe80::1%eth0" -> "zone",
      "1.2.3.4%eth0" -> "zone"
    )
    "be unresolved with a fault and a fixed reason" in {
      for ((entry, reason) <- unusable) {
        withClue(s"'$entry': ") { resolve(s"203.0.113.9, $entry") shouldBe IpResolution.Unresolved(reason, fault = true) }
      }
    }
    "keep a trailing empty entry as an entry, so the caller's entry is never used" in {
      resolve("1.2.3.4,") shouldBe IpResolution.Unresolved("empty", fault = true)
      resolve("1.2.3.4, ") shouldBe IpResolution.Unresolved("empty", fault = true)
    }
    "reject every non-public range, one row each" in {
      val nonPublic = Seq(
        "0.1.2.3", "10.0.0.1", "10.255.255.255", "100.64.0.1", "100.127.255.255", "127.0.0.1", "127.255.255.254",
        "169.254.1.1", "172.16.0.1", "172.31.255.255", "192.168.1.1", "224.0.0.1", "239.255.255.255", "240.0.0.1",
        "255.255.255.255", "::", "::1", "fc00::1", "fd12:3456::1", "fe80::1", "febf::1", "ff02::1", "::ffff:10.0.0.1"
      )
      for (entry <- nonPublic) {
        withClue(s"'$entry': ") {
          resolve(s"203.0.113.9, $entry") shouldBe IpResolution.Unresolved("non_public", fault = true)
        }
      }
    }
    "accept the addresses just outside those ranges" in {
      val publicEntries =
        Seq("1.2.3.4", "11.0.0.1", "100.63.255.255", "100.128.0.1", "126.255.255.255", "128.0.0.1", "172.15.255.255", "172.32.0.1",
          "192.167.255.255", "192.169.0.1", "203.0.113.9", "198.51.100.1", "2001:db8::1", "2606:4700::1", "fec0::1")
      for (entry <- publicEntries) withClue(s"'$entry': ") { resolve(entry) shouldBe a[IpResolution.Resolved] }
    }
  }

  "a peer source" should {
    def peer(text: String): Option[InetAddress] = Some(InetAddress.getByName(text))

    "limit by the peer and ignore every header" in {
      val first = ClientIpResolver.resolve(ClientIpSource.Peer, Seq("1.1.1.1"), peer("203.0.113.5"))
      first shouldBe a[IpResolution.Resolved]
      first shouldBe ClientIpResolver.resolve(ClientIpSource.Peer, Seq("9.9.9.9, 8.8.8.8"), peer("203.0.113.5"))
      first should not be ClientIpResolver.resolve(ClientIpSource.Peer, Nil, peer("203.0.113.6"))
    }
    "not limit a missing, loopback or private peer, and call it no fault" in {
      ClientIpResolver.resolve(ClientIpSource.Peer, Nil, None) shouldBe IpResolution.Unresolved("no_peer", fault = false)
      for (text <- Seq("127.0.0.1", "10.1.2.3", "172.17.0.1", "192.168.0.9", "::1")) {
        withClue(text) {
          ClientIpResolver.resolve(ClientIpSource.Peer, Nil, peer(text)) shouldBe IpResolution.Unresolved("non_public", fault = false)
        }
      }
    }
  }

  "a disabled source" should {
    "never resolve" in {
      ClientIpResolver.resolve(ClientIpSource.Disabled, Seq("203.0.113.7"), peer203) shouldBe
        IpResolution.Unresolved("disabled", fault = false)
    }
  }

  private def peer203: Option[InetAddress] = Some(InetAddress.getByName("203.0.113.7"))
}
