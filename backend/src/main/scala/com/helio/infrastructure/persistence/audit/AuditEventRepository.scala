package com.helio.infrastructure.persistence.audit

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model._
import com.helio.domain.model.AuditEvent.NewAuditEvent
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Persistence for the append-only `audit_events` store (HEL-471). The
 *  append-only guarantee itself lives entirely in the V91 migration (a
 *  statement-level `BEFORE UPDATE OR DELETE`/`BEFORE TRUNCATE` trigger) —
 *  this repository's job is simply to never expose an update or delete
 *  operation, and to route each method to the pool design.md Decision 2
 *  requires. */
class AuditEventRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  import AuditEventRepository._

  private val table = TableQuery[AuditEventTable]

  /** Inserts a new audit row and returns its DB-assigned id. Runs on the
   *  **privileged pool** (`DbContext.withSystemContext`), not the app pool —
   *  three independent reasons, per design.md Decision 2:
   *   1. The store must record pre-auth/system events with a null
   *      `actor_user_id`; the V91 owner policy is restricted to `FOR SELECT`,
   *      so under FORCE ROW LEVEL SECURITY no policy applies to INSERT at
   *      all and every app-pool insert is denied outright, actor-null or not.
   *   2. An audit record must not be contingent on the acting user's own
   *      RLS visibility — the very action worth auditing would otherwise be
   *      the one that can fail to record.
   *   3. Audit writes must be able to record an action by actor A even when
   *      the surrounding request/transaction is scoped to a different user. */
  def append(event: NewAuditEvent): Future[AuditEventId] =
    ctx.withSystemContext(appendAction(event))

  /** [[append]] as a composable `DBIO` for a caller already inside a PRIVILEGED transaction (HEL-1629: the draft save writes
   *  its one audit row in the save's own transaction, so a committed save always has exactly one). */
  def appendAction(event: NewAuditEvent): DBIO[AuditEventId] = {
    val insertQuery =
      (table.map(t => (t.actorUserId, t.actorTokenId, t.source, t.action, t.resourceType, t.resourceId, t.metadata))
        returning table.map(_.id))
    (insertQuery += (
      (
        event.actorUserId.map(u => UUID.fromString(u.value)),
        event.actorTokenId.map(t => UUID.fromString(t.value)),
        AuditSource.asString(event.source),
        event.action,
        event.resourceType,
        event.resourceId,
        event.metadata.compactPrint
      )
    )).map(id => AuditEventId(id.toString))
  }

  /** Owner-scoped: events authored by `actorUserId`, newest-first. The RLS
   *  context user passed to `withUserContext` is `callerUserId` — never
   *  `actorUserId` — so a caller can never widen their own visibility by
   *  passing someone else's actor id as the filter (see design.md Decision 2
   *  and the "RLS context user is the caller, not the filter argument"
   *  scenario in specs/audit-event-persistence). */
  def findByActor(callerUserId: UserId, actorUserId: UserId): Future[Seq[AuditEvent]] = {
    val actorUuid = UUID.fromString(actorUserId.value)
    ctx.withUserContext(callerUserId.value)(
      table.filter(_.actorUserId === actorUuid).sortBy(_.createdAt.desc).result
    ).map(_.map(rowToDomain))
  }

  /** Owner-scoped: events for a given resource. `callerUserId` is the RLS
   *  context user, exactly as in `findByActor` — the method name does not
   *  suggest a user at all, which is precisely why this is documented. */
  def findByResource(callerUserId: UserId, resourceType: String, resourceId: String): Future[Seq[AuditEvent]] =
    ctx.withUserContext(callerUserId.value)(
      table.filter(t => t.resourceType === resourceType && t.resourceId === resourceId)
        .sortBy(_.createdAt.desc)
        .result
    ).map(_.map(rowToDomain))

  /** Owner-scoped, paginated, filtered read for `GET /api/audit-events`
   *  (HEL-488 design.md Decision 1/2). `callerUserId` is ALWAYS the
   *  authenticated caller — never a filter value — and is both the
   *  `withUserContext` RLS session user AND an explicit
   *  `WHERE actor_user_id = ?` clause applied alongside it: the RLS context
   *  is the enforcement backstop (a coding mistake that dropped the explicit
   *  filter would still fail closed), the explicit filter is defense in
   *  depth mirroring `findByActor`'s existing shape. `filters` compose as
   *  AND, on top of (never instead of) that owner scope — there is no
   *  `actorUserId` filter parameter. The order is the caller-selected `sort`
   *  (HEL-2047, default `created_at DESC`) followed by the fixed tiebreak
   *  `created_at DESC, id DESC` ([[AuditEventOrdering]]): a total order, so
   *  `offset`/`limit` paging never skips or duplicates a row when multiple
   *  events share a sort value or a timestamp. Sorting only appends ORDER BY
   *  terms; the owner scope above is unchanged under every sort. */
  def findPaged(
      callerUserId: UserId,
      filters: AuditEventFilters,
      page: Page,
      sort: AuditEventSort = AuditEventSort.Default
  ): Future[PagedResult[AuditEvent]] = {
    val callerUuid = UUID.fromString(callerUserId.value)
    val baseQuery = table
      .filter(_.actorUserId === callerUuid)
      .filterOpt(filters.resourceType)((t, rt) => t.resourceType === rt)
      .filterOpt(filters.resourceId)((t, rid) => t.resourceId === rid)
      .filterOpt(filters.action)((t, a) => t.action === a)
      .filterOpt(filters.source)((t, s) => t.source === AuditSource.asString(s))
      .filterOpt(filters.from)((t, f) => t.createdAt >= f)
      .filterOpt(filters.to)((t, to) => t.createdAt <= to)

    val countAction = baseQuery.length.result
    val sliceAction = baseQuery
      .sortBy(AuditEventOrdering(sort))
      .drop(page.offset)
      .take(page.limit)
      .result

    ctx.withUserContext(callerUserId.value)(
      for {
        total <- countAction
        rows  <- sliceAction
      } yield PagedResult(rows.map(rowToDomain).toVector, total, page.offset, page.limit)
    )
  }

  // No update or delete operation is exposed here, deliberately — the
  // append-only guarantee holds even if one were added (the trigger would
  // reject it), but the repository surface itself should offer no such
  // temptation.

  private def rowToDomain(row: AuditEventRow): AuditEvent =
    AuditEvent(
      id           = AuditEventId(row.id.toString),
      actorUserId  = row.actorUserId.map(u => UserId(u.toString)),
      actorTokenId = row.actorTokenId.map(t => ApiTokenId(t.toString)),
      source       = AuditSource.fromString(row.source)
        .getOrElse(throw new IllegalStateException(s"Unknown audit source in DB: '${row.source}'")),
      action       = row.action,
      resourceType = row.resourceType,
      resourceId   = row.resourceId,
      metadata     = StoredJson.parse(row.metadata),
      createdAt    = row.createdAt
    )
}

/** Optional AND-composed filters for [[AuditEventRepository.findPaged]]
 *  (HEL-488 design.md Decision 3). All fields are `Option`; an absent field
 *  imposes no additional restriction. There is deliberately no
 *  `actorUserId` field — the caller's identity is never a filter, only the
 *  RLS/`callerUserId` argument of `findPaged` itself. */
final case class AuditEventFilters(
    resourceType: Option[String] = None,
    resourceId: Option[String] = None,
    action: Option[String] = None,
    source: Option[AuditSource] = None,
    from: Option[Instant] = None,
    to: Option[Instant] = None
)

object AuditEventRepository {

  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  /** Maps Scala String <-> PostgreSQL JSONB (mirrors
   *  `AlertRuleRepository.jsonbStringType`/`DataSourceRepository.config`). */
  implicit val jsonbStringType: BaseColumnType[String] =
    MappedColumnType.base[String, String](s => s, s => s)

  final case class AuditEventRow(
      id: UUID,
      actorUserId: Option[UUID],
      actorTokenId: Option[UUID],
      source: String,
      action: String,
      resourceType: String,
      resourceId: Option[String],
      metadata: String,
      createdAt: Instant
  )

  class AuditEventTable(tag: Tag) extends Table[AuditEventRow](tag, "audit_events") {
    def id           = column[UUID]("id", O.PrimaryKey)
    def actorUserId  = column[Option[UUID]]("actor_user_id")
    def actorTokenId = column[Option[UUID]]("actor_token_id")
    def source       = column[String]("source")
    def action       = column[String]("action")
    def resourceType = column[String]("resource_type")
    def resourceId   = column[Option[String]]("resource_id")
    def metadata     = column[String]("metadata")(jsonbStringType)
    def createdAt    = column[Instant]("created_at")
    def * = (id, actorUserId, actorTokenId, source, action, resourceType, resourceId, metadata, createdAt) <> (AuditEventRow.tupled, AuditEventRow.unapply)
  }
}
