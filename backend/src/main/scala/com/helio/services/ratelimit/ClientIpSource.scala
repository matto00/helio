package com.helio.services.ratelimit

/** Where the client address of a request comes from (HEL-837 D3). */
sealed trait ClientIpSource

object ClientIpSource {

  /** The Nth entry from the end of `X-Forwarded-For` is the client; N is the number of trusted proxies. */
  final case class Forwarded(hops: Int) extends ClientIpSource

  /** The TCP peer (local development, Docker, e2e). */
  case object Peer extends ClientIpSource

  /** No address limits at all. */
  case object Disabled extends ClientIpSource

  /** A line to log once at start; never carries an address. */
  final case class StartupNote(isError: Boolean, text: String)

  final case class Decision(source: ClientIpSource, notes: Seq[StartupNote])

  val HopsVariable: String   = "RATE_LIMIT_TRUSTED_PROXY_HOPS"
  val CloudRunMarker: String = "K_SERVICE"
  val MaxHops: Int           = 5

  /** Decided once from an env map passed in (a spec never reads the process environment).
   *  - A count of 1..5: forwarded mode.
   *  - Unset, empty or `0`: the TCP peer, except on Cloud Run, where the peer is Google's, so limits are off with an error.
   *  - `off`: limits off (the operator's switch), with a warning.
   *  - Anything else: limits off, with an error. */
  def fromEnv(env: Map[String, String]): Decision = {
    val onCloudRun = env.contains(CloudRunMarker)
    val raw        = env.get(HopsVariable).map(_.trim).filter(_.nonEmpty)
    raw match {
      case Some(v) if v.equalsIgnoreCase("off") =>
        Decision(
          Disabled,
          Seq(StartupNote(isError = false, s"$HopsVariable=off: per-address rate limits are disabled and topology checks are off"))
        )
      case Some(v) =>
        v.toIntOption match {
          case Some(n) if n >= 1 && n <= MaxHops => Decision(Forwarded(n), Nil)
          case Some(0)                           => unset(onCloudRun)
          case _ =>
            Decision(
              Disabled,
              Seq(StartupNote(isError = true, s"$HopsVariable must be 1 to $MaxHops, 0 or off; per-address rate limits are disabled"))
            )
        }
      case None => unset(onCloudRun)
    }
  }

  private def unset(onCloudRun: Boolean): Decision =
    if (onCloudRun)
      Decision(
        Disabled,
        Seq(StartupNote(isError = true, s"$HopsVariable is not set on Cloud Run: per-address rate limits are disabled (set it to the number of trusted proxies)"))
      )
    else Decision(Peer, Nil)
}
