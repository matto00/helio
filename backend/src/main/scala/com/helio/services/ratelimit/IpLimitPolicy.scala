package com.helio.services.ratelimit

/** One per-address budget (HEL-837 D6, D7). `message` is the start of the 429 text; the wait is appended. */
final case class IpLimitPolicy(name: String, limit: Int, windowSeconds: Int, message: String)

/** The four built-in per-address budgets. Variables: `ANON_IP_RATE_LIMIT_PER_WINDOW` (window: the general
 *  `RATE_LIMIT_WINDOW_SECONDS`), `AUTH_REGISTER_IP_LIMIT`, `AUTH_SIGN_IN_IP_LIMIT`, `AUTH_GOOGLE_START_IP_LIMIT`. */
final case class IpRateLimitConfig(
    anonymous: IpLimitPolicy,
    register: IpLimitPolicy,
    signIn: IpLimitPolicy,
    googleStart: IpLimitPolicy,
    // HEL-1716: `POST /api/auth/password-reset/request`, `AUTH_PASSWORD_RESET_IP_LIMIT`.
    passwordReset: IpLimitPolicy
)

object IpRateLimitConfig {
  val DefaultAnonymous: Int   = 1200
  val DefaultRegister: Int    = 20
  val DefaultSignIn: Int      = 50
  val DefaultGoogleStart: Int = 100
  val DefaultPasswordReset: Int = 10

  val RegisterWindowSeconds: Int    = 3600
  val SignInWindowSeconds: Int      = 900
  val GoogleStartWindowSeconds: Int = 900
  val PasswordResetWindowSeconds: Int = 3600

  /** What a spec fixture uses when it builds one route class by hand. */
  val Defaults: IpRateLimitConfig = fromEnv(Map.empty, 60, _ => ())

  /** A missing value is the default; non-numeric or below 1 is the default with a warning (as `LoginThrottleConfig`). */
  def fromEnv(env: Map[String, String], generalWindowSeconds: Int, warn: String => Unit): IpRateLimitConfig = {
    def limit(variable: String, default: Int): Int =
      env.get(variable).map(_.trim).filter(_.nonEmpty) match {
        case None => default
        case Some(raw) =>
          raw.toIntOption.filter(_ >= 1).getOrElse {
            warn(s"$variable='$raw' is not a whole number >= 1; using $default")
            default
          }
      }
    IpRateLimitConfig(
      IpLimitPolicy(
        "anonymous", limit("ANON_IP_RATE_LIMIT_PER_WINDOW", DefaultAnonymous), generalWindowSeconds,
        "Too many requests from your network."
      ),
      IpLimitPolicy(
        "register", limit("AUTH_REGISTER_IP_LIMIT", DefaultRegister), RegisterWindowSeconds,
        "Too many sign-up attempts from your network."
      ),
      IpLimitPolicy(
        "sign_in", limit("AUTH_SIGN_IN_IP_LIMIT", DefaultSignIn), SignInWindowSeconds,
        "Too many sign-in attempts from your network."
      ),
      IpLimitPolicy(
        "google_start", limit("AUTH_GOOGLE_START_IP_LIMIT", DefaultGoogleStart), GoogleStartWindowSeconds,
        "Too many sign-in attempts from your network."
      ),
      IpLimitPolicy(
        "password_reset", limit("AUTH_PASSWORD_RESET_IP_LIMIT", DefaultPasswordReset), PasswordResetWindowSeconds,
        "Too many password reset requests from your network."
      )
    )
  }
}
