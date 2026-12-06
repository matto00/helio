package com.helio.services.auth

import org.slf4j.LoggerFactory

/** Env-sourced limits of the email-keyed login lockout (HEL-499 D6): after `maxFailures` failed attempts for one email
 *  inside `windowSeconds`, that email is locked for `lockoutSeconds`. Defaults are driver-proposed and owner-accepted
 *  (2026-12-05). Read once via [[LoginThrottleConfig.fromEnv]]; specs construct their own values. */
final case class LoginThrottleConfig(maxFailures: Int, windowSeconds: Long, lockoutSeconds: Long)

object LoginThrottleConfig {
  val DefaultMaxFailures: Int     = 5
  val DefaultWindowSeconds: Long  = 900L
  val DefaultLockoutSeconds: Long = 900L
  val Defaults: LoginThrottleConfig = LoginThrottleConfig(DefaultMaxFailures, DefaultWindowSeconds, DefaultLockoutSeconds)

  private val log = LoggerFactory.getLogger(getClass)

  /** A missing value is the default; a non-numeric value or one below 1 is the default with a WARN naming the variable. */
  private def parsePositive(name: String, raw: Option[String], default: Long): Long =
    raw match {
      case None => default
      case Some(v) =>
        v.trim.toLongOption.filter(_ >= 1L) match {
          case Some(n) => n
          case None =>
            log.warn("{}='{}' is not a number >= 1; using the default {}", name, v, default)
            default
        }
    }

  private[auth] def parseMaxFailures(raw: Option[String]): Int =
    parsePositive("AUTH_LOGIN_MAX_FAILURES", raw, DefaultMaxFailures.toLong).min(Int.MaxValue.toLong).toInt
  private[auth] def parseWindowSeconds(raw: Option[String]): Long =
    parsePositive("AUTH_LOGIN_FAILURE_WINDOW_SECONDS", raw, DefaultWindowSeconds)
  private[auth] def parseLockoutSeconds(raw: Option[String]): Long =
    parsePositive("AUTH_LOGIN_LOCKOUT_SECONDS", raw, DefaultLockoutSeconds)

  def fromEnv(): LoginThrottleConfig =
    LoginThrottleConfig(
      parseMaxFailures(sys.env.get("AUTH_LOGIN_MAX_FAILURES")),
      parseWindowSeconds(sys.env.get("AUTH_LOGIN_FAILURE_WINDOW_SECONDS")),
      parseLockoutSeconds(sys.env.get("AUTH_LOGIN_LOCKOUT_SECONDS"))
    )
}
