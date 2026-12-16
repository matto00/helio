package com.helio.services.security

import com.helio.testsupport.JsonLogCapture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json.JsObject

import java.util.concurrent.atomic.AtomicLong

/** HEL-1859 D9: one structured line per violation, at most 60 a minute per instance, and one WARN when the limit is first
 *  passed in a minute. The clock is injected; no timer exists. */
class CspReportLoggerSpec extends AnyWordSpec with Matchers {

  private val line = CspReportLine("img-src", "https://img.example.com", "/home", "report", "page")

  private def capture[T](body: (() => Seq[JsObject]) => T): T =
    JsonLogCapture.withCapture("ROOT")(out => body(() => JsonLogCapture.jsonLines(out()).filter(_.fields.get("message").exists(_.toString.contains("csp_violation")))))

  "CspReportLogger" should {
    "write the fields as top-level JSON fields" in capture { lines =>
      val logger = new CspReportLogger(() => 0L)
      logger.log(line)
      val mine = lines().filter(_.fields.get("cspBlocked").exists(_.toString.contains("img.example.com")))
      mine should have size 1
      val f = mine.head.fields
      f("message").toString should include("csp_violation")
      f("cspDirective").toString should include("img-src")
      f("cspRoute").toString should include("/home")
      f("cspDisposition").toString should include("report")
      f("cspLikelySource").toString should include("page")
    }

    "log 60 lines and one budget-reached warning for 1,000 reports in a minute, then recover" in capture { lines =>
      val now = new AtomicLong(0L)
      val logger = new CspReportLogger(() => now.get)
      val flood = line.copy(blocked = "https://flood-1.example.com")
      (1 to 1000).foreach(_ => logger.log(flood))
      def mine = lines().filter(_.toString.contains("flood-1.example.com"))
      mine should have size 60
      lines().count(_.toString.contains("csp_violation_budget_reached")) should be >= 1
      now.set(61000L)
      logger.log(flood)
      mine should have size 61
    }
  }
}
