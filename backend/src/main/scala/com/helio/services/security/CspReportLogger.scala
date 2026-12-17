package com.helio.services.security

import org.slf4j.{Logger, LoggerFactory, MDC}

/** HEL-1859 D9: writes one structured line per accepted violation report (`csp_violation`, the fields as MDC so
 *  `LogstashEncoder` makes them JSON fields, as `AssistantTelemetry` does), at most `perMinute` per instance. The first report
 *  over the budget in a fixed one-minute window writes one WARN `csp_violation_budget_reached` line at once (no count, no
 *  timer); the rest of that window writes nothing. A constant budget, not an environment variable. The clock is injected. */
final class CspReportLogger(clock: () => Long, perMinute: Int = CspReportLogger.LinesPerMinute) {
  private val log: Logger = LoggerFactory.getLogger(classOf[CspReportLogger])
  private val lock        = new Object
  private var window      = Long.MinValue
  private var written     = 0
  private var warned      = false

  import CspReportLogger.Verdict

  private def admit(): Verdict = lock.synchronized {
    val current = clock() / CspReportLogger.WindowMillis
    if (current != window) {
      window = current
      written = 0
      warned = false
    }
    if (written < perMinute) {
      written += 1
      Verdict.Write
    } else if (!warned) {
      warned = true
      Verdict.BudgetReached
    } else Verdict.Drop
  }

  def log(line: CspReportLine): Unit = admit() match {
    case Verdict.Write =>
      val fields = Vector(
        "cspDirective"    -> line.directive,
        "cspBlocked"      -> line.blocked,
        "cspRoute"        -> line.route,
        "cspDisposition"  -> line.disposition,
        "cspLikelySource" -> line.likelySource
      )
      fields.foreach { case (k, v) => MDC.put(k, v) }
      try log.info("csp_violation")
      finally fields.foreach { case (k, _) => MDC.remove(k) }
    case Verdict.BudgetReached => log.warn("csp_violation_budget_reached")
    case Verdict.Drop          => ()
  }
}

object CspReportLogger {
  val LinesPerMinute: Int = 60
  val WindowMillis: Long  = 60000L

  private sealed trait Verdict
  private object Verdict {
    case object Write         extends Verdict
    case object BudgetReached extends Verdict
    case object Drop          extends Verdict
  }
}
