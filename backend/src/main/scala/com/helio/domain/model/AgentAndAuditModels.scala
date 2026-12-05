package com.helio.domain.model

import java.time.Instant
import spray.json._

// HEL-1983: conversation ids, agent preferences and memory, and the audit trail,
// moved verbatim from `model.scala` (same package: no import-site change).

/** HEL-397 — a server-persisted, owner-scoped, multi-turn authoring conversation (the pre-apply
 *  refinement of a `DashboardProposal`; see `AuthoringConversationRepository`). */
final case class AuthoringConversationId(value: String) extends AnyVal

/** HEL-413 — a server-persisted, owner-scoped journal record of one successfully-applied patch
 *  set, capturing enough of its `EditOutcome`s to power `PatchSetUndoService` later (see
 *  `PatchSetApplicationRepository`). */
final case class PatchSetApplicationId(value: String) extends AnyVal

/** HEL-663 — a server-persisted, owner-scoped, pin-able top-level-assistant conversation (HEL-659):
 *  a slim Postgres metadata row (title/pinned/timestamps) plus a transcript blob stored via the
 *  existing `FileSystem` abstraction (see `AssistantConversationRepository`). Distinct from
 *  `AuthoringConversationId` — that type is HEL-397's pre-apply `DashboardProposal`-refinement
 *  conversation; this one is HEL-659's general-purpose assistant chat history. */
final case class AssistantConversationId(value: String) extends AnyVal

/** HEL-472 (420-A, Agent Memory & Preferences) — a per-user, schema-bounded store of
 *  agent-authoring defaults (series colors, default panel styling, naming conventions), plus a
 *  JSONB `extras` escape hatch for forward-compat. Deliberately named `AgentPreferences` (not the
 *  ticket's literal `UserPreferences`) to avoid colliding with the existing, unrelated
 *  UI-theming feature of that name (`com.helio.api.protocols.AuthProtocol.UserPreferences` /
 *  `UserPreferenceRepository` / `users.preferences` / `PATCH /api/users/me/update`) — see
 *  ticket.md "Escalation Resolution" and design.md "Planner Notes".
 *
 *  `updated_at` is deliberately NOT a field here (design.md Decision 4a): it is a
 *  repository-internal audit column `AgentPreferencesRepository` sets on every upsert and never
 *  reads back — no consumer in this ticket's scope needs it on the domain/wire shape.
 *
 *  `memoryEnabled` (HEL-531 / 420-E) — the agent-memory opt-out flag; `true` unless the caller has
 *  explicitly opted out via `PUT /api/preferences/memory-enabled` (design.md Decision 1/3). */
final case class AgentPreferences(
    userId: UserId,
    defaultSeriesColors: Option[Vector[String]],
    defaultPanelStyle: Option[JsObject],
    namingConventions: Option[JsObject],
    extras: JsObject,
    memoryEnabled: Boolean
)

object AgentPreferences {

  /** The default returned by `AgentPreferencesService.get` when no row has been stored yet for a
   *  user (design.md Decision 3) — every optional field unset, `extras` an empty object,
   *  `memoryEnabled` taken as an explicit parameter (HEL-531 design.md Decision 3: the domain
   *  layer stays pure, no `sys.env` reached from here — the env-var-overridable default lives in
   *  `AgentPreferencesService`). */
  def empty(userId: UserId, memoryEnabled: Boolean): AgentPreferences =
    AgentPreferences(userId, None, None, None, JsObject.empty, memoryEnabled)
}

/** HEL-471 — security audit trail foundation (Audit Logging epic, HEL-435).
 *  Storage/write-path only in this ticket; no route/directive is
 *  instrumented yet and no query API/UI exists (both later tickets). */
final case class AuditEventId(value: String) extends AnyVal

/** Closed set of audit event origins. `System` covers pre-auth and
 *  non-request producers (e.g. a future rate-limit trip event — see
 *  design.md Decision 4) — modelled by shape only, with no reference to any
 *  such producer's code from this change. */
sealed trait AuditSource
object AuditSource {
  case object Ui     extends AuditSource
  case object Pat    extends AuditSource
  case object Mcp    extends AuditSource
  case object System extends AuditSource

  def fromString(s: String): Either[String, AuditSource] = s match {
    case "ui"     => Right(Ui)
    case "pat"    => Right(Pat)
    case "mcp"    => Right(Mcp)
    case "system" => Right(System)
    case other    => Left(s"Unknown audit source: '$other'. Valid values: ui, pat, mcp, system")
  }

  def asString(s: AuditSource): String = s match {
    case Ui     => "ui"
    case Pat    => "pat"
    case Mcp    => "mcp"
    case System => "system"
  }
}

/** A persisted, immutable audit row. `id`/`createdAt` are DB-assigned
 *  defaults (`gen_random_uuid()` / `now()`) and are populated only on read —
 *  callers never mint either. Writes go through [[AuditEvent.NewAuditEvent]],
 *  an id-less pre-persist projection `AuditEventRepository.append` inserts
 *  via Slick `returning`, so the write path never has to invent an id or a
 *  timestamp the database already owns. Carrying `id`/`createdAt` here (not
 *  as `Option`s) keeps read results directly usable by the later
 *  audit-query ticket for paging and linking. */
final case class AuditEvent(
    id: AuditEventId,
    actorUserId: Option[UserId],
    actorTokenId: Option[ApiTokenId],
    source: AuditSource,
    action: String,
    resourceType: String,
    resourceId: Option[String],
    metadata: JsValue,
    createdAt: Instant
)

object AuditEvent {

  /** The pre-persist shape `AuditEventRepository.append` accepts — no `id`,
   *  no `createdAt`; both come from the row's DB defaults. */
  final case class NewAuditEvent(
      actorUserId: Option[UserId],
      actorTokenId: Option[ApiTokenId],
      source: AuditSource,
      action: String,
      resourceType: String,
      resourceId: Option[String],
      metadata: JsValue
  )
}

final case class AgentMemoryId(value: String) extends AnyVal

/** HEL-478 (420-B, Agent Memory & Preferences) — the free-form-memory half of the epic, sibling
 *  to the structured `AgentPreferences` store (420-A). `kind` is a closed allow-list
 *  (`fact`/`goal`/`preference-note`, see [[AgentMemoryKind]]); `content` is free text. Multi-row
 *  per owner (like `ApiToken`), not a single-row-per-user JSONB blob (unlike
 *  `AgentPreferences`) — see design.md Decision 1. `lastUsedAt` drives the per-user cap's
 *  oldest-`lastUsedAt`-then-`createdAt` eviction ordering (design.md Decision 3). */
final case class AgentMemoryEntry(
    id: AgentMemoryId,
    ownerId: UserId,
    kind: AgentMemoryKind,
    content: String,
    createdAt: Instant,
    lastUsedAt: Option[Instant]
)

/** Closed allow-list for `AgentMemoryEntry.kind` — mirrors `ScheduleKind`'s `fromString`/
 *  `asString` pattern (enum validation kept in Scala, not Postgres; see V82's migration
 *  comment). */
sealed trait AgentMemoryKind
object AgentMemoryKind {
  case object Fact           extends AgentMemoryKind
  case object Goal           extends AgentMemoryKind
  case object PreferenceNote extends AgentMemoryKind

  def fromString(s: String): Either[String, AgentMemoryKind] = s match {
    case "fact"            => Right(Fact)
    case "goal"            => Right(Goal)
    case "preference-note" => Right(PreferenceNote)
    case other             => Left(s"Unknown agent memory kind: '$other'. Valid values: fact, goal, preference-note")
  }

  def asString(k: AgentMemoryKind): String = k match {
    case Fact           => "fact"
    case Goal           => "goal"
    case PreferenceNote => "preference-note"
  }
}
