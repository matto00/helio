package com.helio.services.ratelimit

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.mutable.ListBuffer

/** HEL-837 D6: the four per-address budgets and their variables. */
class IpRateLimitConfigSpec extends AnyWordSpec with Matchers {

  private def load(env: Map[String, String], window: Int = 60): (IpRateLimitConfig, Seq[String]) = {
    val warnings = ListBuffer.empty[String]
    val cfg      = IpRateLimitConfig.fromEnv(env, window, w => { warnings += w; () })
    (cfg, warnings.toSeq)
  }

  "the defaults" should {
    "be 1200 per general window, 20 per hour, 50 and 100 per 15 minutes" in {
      val (cfg, warnings) = load(Map.empty, window = 45)
      cfg.anonymous shouldBe IpLimitPolicy("anonymous", 1200, 45, cfg.anonymous.message)
      cfg.register shouldBe IpLimitPolicy("register", 20, 3600, cfg.register.message)
      cfg.signIn shouldBe IpLimitPolicy("sign_in", 50, 900, cfg.signIn.message)
      cfg.googleStart shouldBe IpLimitPolicy("google_start", 100, 900, cfg.googleStart.message)
      warnings shouldBe empty
    }
    "say sign-up and sign-in in the refusal text and never mention an account" in {
      val (cfg, _) = load(Map.empty)
      cfg.register.message should include("sign-up")
      cfg.signIn.message should include("sign-in")
      Seq(cfg.anonymous, cfg.register, cfg.signIn, cfg.googleStart).foreach(_.message.toLowerCase should not include "account")
    }
  }

  "the report budget (HEL-1859)" should {
    "default to 20 per fixed 60 s, whatever the general window is" in {
      val (cfg, warnings) = load(Map.empty, window = 45)
      cfg.cspReport shouldBe IpLimitPolicy("csp_report", 20, 60, cfg.cspReport.message)
      warnings shouldBe empty
    }
    "be set by CSP_REPORT_IP_LIMIT and fall back with a warning naming it" in {
      load(Map("CSP_REPORT_IP_LIMIT" -> "7"))._1.cspReport.limit shouldBe 7
      val (cfg, warnings) = load(Map("CSP_REPORT_IP_LIMIT" -> "0"))
      cfg.cspReport.limit shouldBe 20
      warnings.head should include("CSP_REPORT_IP_LIMIT")
    }
  }

  "the webhook budgets (HEL-604, HEL-2271)" should {
    "default to 600 for token deliveries and 6000 for signed ones, each per 60 s" in {
      val (cfg, warnings) = load(Map.empty, window = 45)
      cfg.webhookIngest shouldBe IpLimitPolicy("webhook_ingest", 600, 60, cfg.webhookIngest.message)
      cfg.webhookSignedIngest shouldBe IpLimitPolicy("webhook_signed_ingest", 6000, 60, cfg.webhookSignedIngest.message)
      warnings shouldBe empty
    }
    "be set apart, and fall back with a warning naming the variable" in {
      val set = load(Map("WEBHOOK_INGEST_IP_LIMIT" -> "8", "WEBHOOK_SIGNED_INGEST_IP_LIMIT" -> "9"))._1
      (set.webhookIngest.limit, set.webhookSignedIngest.limit) shouldBe ((8, 9))
      val (cfg, warnings) = load(Map("WEBHOOK_SIGNED_INGEST_IP_LIMIT" -> "none"))
      cfg.webhookSignedIngest.limit shouldBe 6000
      warnings.head should include("WEBHOOK_SIGNED_INGEST_IP_LIMIT")
    }
  }

  "the variables" should {
    "override each budget" in {
      val (cfg, warnings) = load(
        Map("ANON_IP_RATE_LIMIT_PER_WINDOW" -> "7", "AUTH_REGISTER_IP_LIMIT" -> "3", "AUTH_SIGN_IN_IP_LIMIT" -> "4", "AUTH_GOOGLE_START_IP_LIMIT" -> "5")
      )
      (cfg.anonymous.limit, cfg.register.limit, cfg.signIn.limit, cfg.googleStart.limit) shouldBe ((7, 3, 4, 5))
      warnings shouldBe empty
    }
    "fall back to the default with a warning naming the variable for non-numeric or below 1" in {
      for (bad <- Seq("abc", "0", "-3", "1.5")) {
        val (cfg, warnings) = load(Map("AUTH_REGISTER_IP_LIMIT" -> bad))
        withClue(bad) {
          cfg.register.limit shouldBe 20
          warnings should have size 1
          warnings.head should include("AUTH_REGISTER_IP_LIMIT")
        }
      }
    }
  }
}
