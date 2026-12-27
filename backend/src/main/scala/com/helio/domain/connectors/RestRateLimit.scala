package com.helio.domain.connectors

import spray.json._

/** How a REST source copes with an API's rate limit (HEL-597). Every field stays `Option` so a stored config echoes back
 *  exactly the keys that were written; the `effective*` members apply the defaults. */
final case class RestRateLimit(
    maxRetries: Option[Int] = None,
    maxWaitSeconds: Option[Int] = None,
    retryOn503: Option[Boolean] = None,
    minIntervalMs: Option[Int] = None
) {
  def effectiveMaxRetries: Int      = maxRetries.getOrElse(RestRateLimit.DefaultMaxRetries)
  def effectiveMaxWaitSeconds: Int  = maxWaitSeconds.getOrElse(RestRateLimit.DefaultMaxWaitSeconds)
  def effectiveRetryOn503: Boolean  = retryOn503.getOrElse(false)
  def effectiveMinIntervalMs: Int   = minIntervalMs.getOrElse(0)
}

object RestRateLimit {
  val DefaultMaxRetries    = 3
  val DefaultMaxWaitSeconds = 60
  val MaxMaxWaitSeconds     = 120

  /** What an absent `rateLimit` means. */
  val Defaults: RestRateLimit = RestRateLimit()

  private val keys = Set("maxRetries", "maxWaitSeconds", "retryOn503", "minIntervalMs")

  /** Total: every malformed shape is a `Left` naming the field; an unknown key is refused only inside this object. */
  def parse(json: JsValue): Either[String, RestRateLimit] = json match {
    case JsObject(fields) =>
      fields.keys.find(!keys.contains(_)) match {
        case Some(k) => Left(s"rateLimit.$k is not accepted")
        case None =>
          for {
            retries  <- optInt(fields, "maxRetries", 0, 10)
            wait     <- optInt(fields, "maxWaitSeconds", 1, MaxMaxWaitSeconds)
            on503    <- optBool(fields, "retryOn503")
            interval <- optInt(fields, "minIntervalMs", 0, 60000)
          } yield RestRateLimit(retries, wait, on503, interval)
      }
    case _ => Left("rateLimit must be an object")
  }

  def toJson(r: RestRateLimit): JsObject = JsObject(
    Seq(
      r.maxRetries.map("maxRetries" -> JsNumber(_)),
      r.maxWaitSeconds.map("maxWaitSeconds" -> JsNumber(_)),
      r.retryOn503.map("retryOn503" -> JsBoolean(_)),
      r.minIntervalMs.map("minIntervalMs" -> JsNumber(_))
    ).flatten.toMap
  )

  private def optInt(f: Map[String, JsValue], k: String, lo: Int, hi: Int): Either[String, Option[Int]] =
    f.get(k) match {
      case None                                           => Right(None)
      case Some(JsNumber(n)) if n.isWhole && n >= lo && n <= hi => Right(Some(n.toInt))
      case Some(_)                                        => Left(s"rateLimit.$k must be an integer from $lo to $hi")
    }

  private def optBool(f: Map[String, JsValue], k: String): Either[String, Option[Boolean]] =
    f.get(k) match {
      case None                => Right(None)
      case Some(JsBoolean(b)) => Right(Some(b))
      case Some(_)             => Left(s"rateLimit.$k must be a boolean")
    }
}
