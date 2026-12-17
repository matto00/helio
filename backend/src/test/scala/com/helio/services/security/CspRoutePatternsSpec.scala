package com.helio.services.security

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1859 D9: the production route list is the shared fixture (`frontend/src/hosting/routePatterns.test.ts` compares the
 *  same fixture with the router), so a new route cannot silently be logged as `other`. */
class CspRoutePatternsSpec extends AnyWordSpec with Matchers {
  private val fixture: Vector[String] =
    JsonParser(Files.readString(Paths.get("../shared-test-fixtures/csp-reports/route-patterns.json")))
      .asJsObject.fields("patterns").asInstanceOf[JsArray].elements.collect { case JsString(p) => p }

  "CspRoutePatterns" should {
    "be exactly the fixture" in {
      CspRoutePatterns.patterns.sorted shouldBe fixture.sorted
    }
    "match a pattern with its own parameters filled in, with or without a trailing slash" in {
      CspRoutePatterns.matchPath("/dashboards/abc/panels") shouldBe "/dashboards/:dashboardId/panels"
      CspRoutePatterns.matchPath("/dashboards/abc/panels/") shouldBe "/dashboards/:dashboardId/panels"
      CspRoutePatterns.matchPath("/dashboards/abc") shouldBe "/dashboards/:id"
      CspRoutePatterns.matchPath("/home") shouldBe "/home"
      CspRoutePatterns.matchPath("/") shouldBe "/"
    }
    "never return any part of an unknown path" in {
      CspRoutePatterns.matchPath("/home/secret-xyz") shouldBe "other"
      CspRoutePatterns.matchPath("/dashboards/a/b/c") shouldBe "other"
    }
  }
}
