package com.helio.domain.util

import com.helio.domain.model.ScheduleKind

import java.time.Instant

/** HEL-2258 D1: what makes a schedule "live", and when a live schedule is next due. */
object ScheduleCadence {

  /** The same pattern as the generated column `pipeline_schedules.is_live` (V179): an interval of 0 to 59 seconds. */
  private val LivePattern = "^0*[1-5]?[0-9]s$".r

  def isLive(kind: ScheduleKind, expression: String): Boolean =
    kind == ScheduleKind.Interval && LivePattern.pattern.matcher(expression).matches()

  /** The period of a live expression; `None` for anything not live, and for a zero period (which the API refuses). */
  def livePeriodSeconds(kind: ScheduleKind, expression: String): Option[Long] =
    if (!isLive(kind, expression)) None else expression.dropRight(1).toLongOption.filter(_ > 0)

  private val IntervalPattern = "^(\\d+)(s|m|h|d)$".r

  /** D12: a schedule that fires every minute or faster, which is what the "Live" badge marks: an interval of 60 s or
   *  less, or a cron expression whose five fields each match every value. */
  def isFrequent(kind: ScheduleKind, expression: String): Boolean =
    kind match {
      case ScheduleKind.Interval =>
        expression match {
          case IntervalPattern(n, unit) =>
            n.toLongOption.exists(v => v > 0 && ((unit == "s" && v <= 60) || (unit == "m" && v == 1)))
          case _ => false
        }
      case ScheduleKind.Cron => CronSchedule.matchesEveryMinute(expression)
    }

  /** D4: the due time plus the period, so times do not drift; `now` plus the period when that has already passed, so missed
   *  times are not replayed. */
  def nextLive(due: Instant, now: Instant, periodSeconds: Long): Instant = {
    val onGrid = due.plusSeconds(periodSeconds)
    if (onGrid.isAfter(now)) onGrid else now.plusSeconds(periodSeconds)
  }
}
