package com.helio.services.pipelines

/** HEL-2258: the limits of live schedules (design.md D5, D7).
 *
 *  @param maxFree / maxBeta / maxOwner how many enabled live schedules an account of that tier may have
 *  @param runsPerBackend how many live runs one backend executes at once */
final case class LiveScheduleConfig(maxFree: Int, maxBeta: Int, maxOwner: Int, runsPerBackend: Int) {
  /** The fastest interval a live schedule may have. */
  val minIntervalSeconds: Long = 5L
  /** How many of one owner's live runs one backend executes at once, so one account's slow provider holds only itself back. */
  val runsPerOwner: Int = 3
  /** D10: with no watcher for `idleAfterSeconds`, a live schedule runs once per `idlePeriodSeconds`. */
  val idleAfterSeconds: Long  = 300L
  val idlePeriodSeconds: Long = 60L

  def maxLiveByTier: Map[String, Int] = Map("free" -> maxFree, "beta" -> maxBeta, "owner" -> maxOwner)
}

object LiveScheduleConfig {
  val Defaults: LiveScheduleConfig = LiveScheduleConfig(maxFree = 0, maxBeta = 3, maxOwner = 10, runsPerBackend = 16)

  def fromEnv(env: Map[String, String] = sys.env): LiveScheduleConfig = {
    def read(name: String, default: Int, min: Int): Int =
      env.get(name).flatMap(_.toIntOption).filter(_ >= min).getOrElse(default)
    LiveScheduleConfig(
      maxFree = read("LIVE_SCHEDULES_MAX_FREE", Defaults.maxFree, min = 0),
      maxBeta = read("LIVE_SCHEDULES_MAX_BETA", Defaults.maxBeta, min = 0),
      maxOwner = read("LIVE_SCHEDULES_MAX_OWNER", Defaults.maxOwner, min = 0),
      runsPerBackend = read("LIVE_RUNS_MAX_CONCURRENT", Defaults.runsPerBackend, min = 1)
    )
  }
}
