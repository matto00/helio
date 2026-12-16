package com.helio.services.ratelimit

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-837 D3: the address source is decided from an env map passed in, never from the process environment. */
class ClientIpSourceSpec extends AnyWordSpec with Matchers {

  private val Var   = "RATE_LIMIT_TRUSTED_PROXY_HOPS"
  private val Cloud = Map("K_SERVICE" -> "helio-backend")

  private def decide(env: Map[String, String]) = ClientIpSource.fromEnv(env)

  "off Cloud Run" should {
    "use the TCP peer when the count is unset, empty or 0, with no log line" in {
      for (env <- Seq(Map.empty[String, String], Map(Var -> ""), Map(Var -> "0"), Map(Var -> " 0 "))) {
        withClue(env.toString) { decide(env) shouldBe ClientIpSource.Decision(ClientIpSource.Peer, Nil) }
      }
    }
    "use the forwarded chain for a count of 1 to 5, trimmed" in {
      for (n <- 1 to 5) decide(Map(Var -> s" $n ")) shouldBe ClientIpSource.Decision(ClientIpSource.Forwarded(n), Nil)
    }
    "disable limits with an error naming the variable for any invalid count" in {
      for (bad <- Seq("6", "-1", "abc", "1.5", "2x", "99999999999")) {
        val d = decide(Map(Var -> bad))
        withClue(bad) {
          d.source shouldBe ClientIpSource.Disabled
          d.notes.map(_.isError) shouldBe Seq(true)
          d.notes.head.text should include(Var)
        }
      }
    }
    "disable limits with a warning for off, in any case" in {
      for (off <- Seq("off", "OFF", " Off ")) {
        val d = decide(Map(Var -> off))
        d.source shouldBe ClientIpSource.Disabled
        d.notes.map(_.isError) shouldBe Seq(false)
        d.notes.head.text should include(Var)
      }
    }
  }

  "on Cloud Run" should {
    "disable limits with an error when the count is unset, empty or 0 (Google's peer is never a key)" in {
      for (env <- Seq(Cloud, Cloud + (Var -> ""), Cloud + (Var -> "0"))) {
        val d = decide(env)
        withClue(env.toString) {
          d.source shouldBe ClientIpSource.Disabled
          d.notes.map(_.isError) shouldBe Seq(true)
          d.notes.head.text should include(Var)
        }
      }
    }
    "use the forwarded chain for a valid count" in {
      decide(Cloud + (Var -> "1")) shouldBe ClientIpSource.Decision(ClientIpSource.Forwarded(1), Nil)
      decide(Cloud + (Var -> "2")).source shouldBe ClientIpSource.Forwarded(2)
    }
    "disable limits for an invalid count (error) and for off (warning)" in {
      val bad = decide(Cloud + (Var -> "7"))
      bad.source shouldBe ClientIpSource.Disabled
      bad.notes.map(_.isError) shouldBe Seq(true)
      val off = decide(Cloud + (Var -> "off"))
      off.source shouldBe ClientIpSource.Disabled
      off.notes.map(_.isError) shouldBe Seq(false)
    }
  }

  "no log text" should {
    "carry an address" in {
      val all = Seq("7", "abc", "off").flatMap(v => decide(Cloud + (Var -> v)).notes.map(_.text))
      all.foreach(_ should not include regex("""\d+\.\d+\.\d+\.\d+"""))
    }
  }
}
