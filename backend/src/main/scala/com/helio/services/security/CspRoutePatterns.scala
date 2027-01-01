package com.helio.services.security

import scala.util.matching.Regex

/** HEL-1859 D9: the page route patterns a violation report may name (`/dashboards/:dashboardId/panels`), so the log line
 *  carries a fixed string and never any part of the visitor's real path. The list is the shared fixture
 *  `shared-test-fixtures/csp-reports/route-patterns.json`; `CspRoutePatternsSpec` and a jest test compare it with the router
 *  and the static pages, so a new route cannot silently become `other`. */
object CspRoutePatterns {

  val Other: String = "other"

  val patterns: Vector[String] = Vector(
    "/",
    "/privacy",
    "/terms",
    "/sw.js",
    "/login",
    "/login/verify",
    "/register",
    "/auth/callback",
    "/dashboards/:dashboardId/panels",
    "/connectors/complete",
    "/verify-email",
    "/reset-password",
    "/forgot-password",
    "/connect/mcp",
    "/home",
    "/alerts",
    "/dashboards",
    "/dashboards/:id",
    "/sources",
    "/sources/:id",
    "/pipelines",
    "/pipelines/:id",
    "/connectors",
    "/chat",
    "/settings",
    "/admin/usage",
    "/proposals/review",
    "/patch-sets/review",
    "/pipeline-proposals/review",
    "/combined-proposals/review"
  )

  private val compiled: Vector[(String, Regex)] = patterns.map { p =>
    val body = p.split("/", -1).map(seg => if (seg.startsWith(":")) "[^/]+" else Regex.quote(seg)).mkString("/")
    // React Router also matches one trailing slash.
    p -> (if (p == "/") "^/$".r else s"^$body/?$$".r)
  }

  /** The matching pattern for a URL path, else `other`: never any part of the path itself. */
  def matchPath(path: String): String =
    compiled.collectFirst { case (pattern, re) if re.matches(path) => pattern }.getOrElse(Other)
}
