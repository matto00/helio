package com.helio.services.googlesheets

/** HEL-492 D4: the one scope the Sheets grant ever asks for, and the set Google may echo back with it. */
object GoogleSheetsScopes {

  /** The consent URL's `scope` is exactly this. Never a write scope. */
  val Readonly: String = "https://www.googleapis.com/auth/spreadsheets.readonly"

  /** Everything the callback accepts in Google's returned `scope`: the read-only scope plus the sign-in scopes Google may
   *  echo for a user who signed in with Google earlier. Anything else (a Drive or write scope) refuses the grant. */
  val Allowed: Set[String] = Set(
    Readonly,
    "openid",
    "email",
    "profile",
    "https://www.googleapis.com/auth/userinfo.email",
    "https://www.googleapis.com/auth/userinfo.profile"
  )

  def split(scope: String): Set[String] = scope.split("\\s+").filter(_.nonEmpty).toSet

  /** True only when `scope` holds the read-only scope and nothing outside [[Allowed]]. Fails closed on an empty value. */
  def acceptable(scope: String): Boolean = {
    val granted = split(scope)
    granted.contains(Readonly) && granted.subsetOf(Allowed)
  }
}
