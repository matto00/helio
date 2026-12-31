package com.helio.domain.model

import java.time.Instant
import spray.json._

// HEL-1983: alert rules, schedules and alert events,
// moved verbatim from `model.scala` (same package: no import-site change).

/** HEL-447 — alerting persistence foundation (no evaluation logic here; that
 *  is the engine ticket, HEL-455). Mirrors the `Role` enum pattern. */
sealed trait Severity
object Severity {
  case object Info     extends Severity
  case object Warning  extends Severity
  case object Critical extends Severity

  def fromString(s: String): Either[String, Severity] = s match {
    case "info"     => Right(Info)
    case "warning"  => Right(Warning)
    case "critical" => Right(Critical)
    case other      => Left(s"Unknown severity: '$other'. Valid values: info, warning, critical")
  }

  def asString(s: Severity): String = s match {
    case Info     => "info"
    case Warning  => "warning"
    case Critical => "critical"
  }
}

/** Comparator kinds understood inside an `AlertRule.condition` jsonb blob.
 *  Not a DB column of its own — `condition` stays an opaque `JsValue` at the
 *  domain layer (design.md Decision: "condition representation") so future
 *  condition kinds don't require a migration. This enum exists purely so the
 *  service layer can validate the `comparator` key's value on write. */
sealed trait Comparator
object Comparator {
  case object Gt  extends Comparator
  case object Gte extends Comparator
  case object Lt  extends Comparator
  case object Lte extends Comparator
  case object Eq  extends Comparator
  case object Neq extends Comparator

  def fromString(s: String): Either[String, Comparator] = s match {
    case "gt"  => Right(Gt)
    case "gte" => Right(Gte)
    case "lt"  => Right(Lt)
    case "lte" => Right(Lte)
    case "eq"  => Right(Eq)
    case "neq" => Right(Neq)
    case other => Left(s"Unknown comparator: '$other'. Valid values: gt, gte, lt, lte, eq, neq")
  }

  def asString(c: Comparator): String = c match {
    case Gt  => "gt"
    case Gte => "gte"
    case Lt  => "lt"
    case Lte => "lte"
    case Eq  => "eq"
    case Neq => "neq"
  }
}

/** Durable alert rule definition. Storage-only (HEL-447) — evaluation
 *  (HEL-455) and event/state persistence (HEL-466) are later tickets in the
 *  chain. `condition` is opaque `jsonb` (comparator + threshold + optional
 *  window params) so richer condition kinds can be added without a
 *  migration; the service validates only the `comparator`/`threshold` keys
 *  on write and passes the rest through unchanged. */
final case class AlertRule(
    id: AlertRuleId,
    ownerId: UserId,
    metric: String,
    condition: JsValue,
    name: String,
    enabled: Boolean,
    severity: Severity,
    createdAt: Instant,
    updatedAt: Instant,
    // HEL-904 (Outputs remodel): the Output this rule evaluates against.
    // `targetDataTypeId` is retired as of task 3.1 — every rule now targets
    // an Output (backfilled by the V94 migration's step (f)); every new
    // rule created via `AlertRuleService.create` resolves an `OutputId`
    // up front, so this is non-`Option` at the domain layer.
    targetOutputId: OutputId
)

/** HEL-414 — scheduled-runs data model foundation (no runtime firing here;
 *  that is the sibling poller ticket, HEL-415). Mirrors the `Severity` enum
 *  pattern. */
sealed trait ScheduleKind
object ScheduleKind {
  case object Cron     extends ScheduleKind
  case object Interval extends ScheduleKind

  def fromString(s: String): Either[String, ScheduleKind] = s match {
    case "cron"     => Right(Cron)
    case "interval" => Right(Interval)
    case other      => Left(s"Unknown schedule kind: '$other'. Valid values: cron, interval")
  }

  def asString(k: ScheduleKind): String = k match {
    case Cron     => "cron"
    case Interval => "interval"
  }
}

/** Durable per-pipeline schedule (cron or interval), at most one per
 *  pipeline. Storage-only (HEL-414) — `nextRunAt`/`lastRunAt` are persisted
 *  as nullable, caller-supplied fields but never computed here; that is
 *  HEL-415's poller. Owner-scoped indirectly via `pipelineId` (V62's RLS
 *  joins to `pipelines.owner_id`) — no `ownerId` field of its own, mirroring
 *  `pipeline_steps`/`pipeline_runs`. */
final case class PipelineSchedule(
    id: PipelineScheduleId,
    pipelineId: PipelineId,
    kind: ScheduleKind,
    expression: String,
    enabled: Boolean,
    timezone: String,
    nextRunAt: Option[Instant],
    lastRunAt: Option[Instant],
    createdAt: Instant,
    updatedAt: Instant,
    // HEL-2258 D8: set only while the system has set this schedule to one minute; the next write by the owner clears them.
    slowedFrom: Option[String] = None,
    slowedReason: Option[String] = None
)

final case class AlertEventId(value: String) extends AnyVal

/** Lifecycle state of an [[AlertEvent]] — see `AlertEventStateMachine` for the
 *  single source of truth on legal transitions between these values. */
sealed trait AlertEventState
object AlertEventState {
  case object Firing       extends AlertEventState
  case object Resolved     extends AlertEventState
  case object Acknowledged extends AlertEventState
  case object Snoozed      extends AlertEventState

  def fromString(s: String): Either[String, AlertEventState] = s match {
    case "firing"       => Right(Firing)
    case "resolved"     => Right(Resolved)
    case "acknowledged" => Right(Acknowledged)
    case "snoozed"       => Right(Snoozed)
    case other          => Left(s"Unknown alert event state: '$other'. Valid values: firing, resolved, acknowledged, snoozed")
  }

  def asString(s: AlertEventState): String = s match {
    case Firing       => "firing"
    case Resolved     => "resolved"
    case Acknowledged => "acknowledged"
    case Snoozed      => "snoozed"
  }
}

/** Closed set of actions accepted by `AlertEventStateMachine.transition`.
 *  `ReFire` models a breach re-observed against an event that is already
 *  active (not `resolved`) — see design.md's "ReFire is legal from every
 *  active state" decision for the full rationale on each of its four
 *  branches (`firing`/`acknowledged`/unexpired-`snoozed` refresh in place;
 *  expired-`snoozed` additionally flips to `firing`). */
sealed trait AlertEventAction
object AlertEventAction {
  case object Acknowledge                                                              extends AlertEventAction
  final case class Snooze(until: Instant)                                              extends AlertEventAction
  case object Resolve                                                                  extends AlertEventAction
  final case class ReFire(value: JsValue, severity: Severity, pipelineRunId: Option[String]) extends AlertEventAction
}

/** Durable, de-duplicated alert event (HEL-455). At most one *active*
 *  (non-resolved) event exists per `alertRuleId` at any time — see
 *  `AlertEventRepository.upsertFiringInternal` for the dedup/upsert path and
 *  `AlertEventStateMachine` for the single-source-of-truth transition
 *  function every mutation (user-driven or engine-driven) goes through.
 *  `ownerId`/`targetOutputId` are denormalized from the parent `AlertRule`
 *  at creation (design.md Decision: "Table shape"). `pipelineRunId` is
 *  unenforced (no FK) — pipeline runs are ephemeral execution records. */
final case class AlertEvent(
    id: AlertEventId,
    alertRuleId: AlertRuleId,
    ownerId: UserId,
    targetOutputId: OutputId,
    value: JsValue,
    pipelineRunId: Option[String],
    severity: Severity,
    state: AlertEventState,
    firstFiredAt: Instant,
    lastEvaluatedAt: Instant,
    resolvedAt: Option[Instant],
    acknowledgedAt: Option[Instant],
    snoozedUntil: Option[Instant]
)
