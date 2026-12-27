package com.helio.infrastructure.persistence.patchsets

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model.{AuthenticatedUser, PatchSetApplicationId, StoredJson, UserId}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Owner-scoped Slick repository for the `patch_set_applications` table (HEL-413 design.md D1/D2/
 *  D3) — mirrors `AuthoringConversationRepository`'s `withUserContext` + JSONB-column-mapping
 *  conventions exactly. A row is written once, by `PatchSetApplyService.apply`'s terminal success
 *  branch, and read once, by `PatchSetUndoService.undo` — no update method exists (the journal is
 *  immutable once written).
 *
 *  `edits` holds `JournaledEdit`s — a repository-internal shape distinct from `EditOutcome`
 *  (the `/apply` wire response type): it additionally carries `targetKind`/`op` (needed to
 *  reconstruct the right per-kind inverse once detached from the original `PatchSet` request) and
 *  `rawResultingConfig` (design.md D2a's panel-update-only raw config snapshot, which must never
 *  reach the `/apply` response). */
class PatchSetApplicationRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  import PatchSetApplicationRepository._

  private val table = TableQuery[PatchSetApplicationTable]

  private def rowToRecord(row: PatchSetApplicationRow): PatchSetApplicationRecord =
    PatchSetApplicationRecord(
      id        = PatchSetApplicationId(row.id),
      ownerId   = UserId(row.ownerId.toString),
      appliedAt = row.appliedAt,
      edits     = row.edits,
      createdAt = row.createdAt
    )

  private def recordToRow(r: PatchSetApplicationRecord): PatchSetApplicationRow =
    PatchSetApplicationRow(
      id        = r.id.value,
      ownerId   = UUID.fromString(r.ownerId.value),
      appliedAt = r.appliedAt,
      edits     = r.edits,
      createdAt = r.createdAt
    )

  /** Inserts a fresh application row, then prunes that SAME owner's rows beyond the `keepN`
   *  most-recent (default 20, design.md D3), atomically in the SAME `withUserContext`
   *  transaction — the insert and the prune's `DELETE ... NOT IN (SELECT id ... ORDER BY
   *  applied_at DESC LIMIT keepN)` both run as one write, mirroring
   *  `PipelineRunRepository.deleteOldRunsInternal`'s existing precedent (never a non-atomic
   *  SELECT-then-DELETE round trip). Runs in `record.ownerId`'s user context so the V79 RLS
   *  policy's `WITH CHECK` (implied by the bare `USING` clause on `INSERT`) is satisfied. */
  def create(record: PatchSetApplicationRecord, keepN: Int = 20): Future[PatchSetApplicationRecord] =
    ctx.withUserContext(record.ownerId.value)(createAction(record, keepN)).map(_ => record)

  /** The insert-then-prune body of [[create]] as a composable `DBIO` (HEL-1629), so the atomic draft save journals in its own
   *  transaction. The caller picks the pool: the save runs privileged, where the row is owned by the ACTING user all the same
   *  (the owner id is a column of the record, not the session). */
  def createAction(record: PatchSetApplicationRecord, keepN: Int = 20): DBIO[Int] =
    (table += recordToRow(record)) andThen pruneBeyond(UUID.fromString(record.ownerId.value), keepN)

  private def pruneBeyond(ownerUuid: UUID, keepN: Int) = {
    val keepIds = table.filter(_.ownerId === ownerUuid).sortBy(_.appliedAt.desc).take(keepN).map(_.id)
    table.filter(r => r.ownerId === ownerUuid && !r.id.in(keepIds)).delete
  }

  /** Apply-once claim (HEL-1522, V131): `true` when this call recorded `(owner, proposalId)`, `false` when the owner
   *  had already claimed it. The primary key makes concurrent claims race-safe -- at most one insert wins. Runs in the
   *  owner's user context so the FORCE-RLS owner policy's check is satisfied. */
  def claimProposal(user: AuthenticatedUser, proposalId: String): Future[Boolean] =
    ctx.withUserContext(user.id.value)(
      sqlu"""INSERT INTO patch_set_applied_proposals (owner_id, proposal_id)
             VALUES (${user.id.value}::uuid, $proposalId) ON CONFLICT DO NOTHING"""
    ).map(_ > 0)

  /** Releases a claim whose apply left no write behind. */
  def releaseProposal(user: AuthenticatedUser, proposalId: String): Future[Unit] =
    ctx.withUserContext(user.id.value)(
      sqlu"DELETE FROM patch_set_applied_proposals WHERE owner_id = ${user.id.value}::uuid AND proposal_id = $proposalId"
    ).map(_ => ())

  /** Records which journaled application a claim produced. */
  def attachApplication(user: AuthenticatedUser, proposalId: String, applicationId: String): Future[Unit] =
    ctx.withUserContext(user.id.value)(
      sqlu"""UPDATE patch_set_applied_proposals SET application_id = $applicationId
             WHERE owner_id = ${user.id.value}::uuid AND proposal_id = $proposalId"""
    ).map(_ => ())

  /** Owner-scoped findById — RLS-scoped via `withUserContext` AND an explicit `ownerId` filter
   *  (defense-in-depth, mirrors `AuthoringConversationRepository.findById`). A missing id, a
   *  foreign-owned id, and a pruned-away id are all indistinguishable: every one resolves to
   *  `None` (design.md D3 — "a pruned-away id later 404s on undo exactly like an unowned/
   *  nonexistent one — no special-cased response"). */
  def findById(id: PatchSetApplicationId, user: AuthenticatedUser): Future[Option[PatchSetApplicationRecord]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      table.filter(r => r.id === id.value && r.ownerId === ownerUuid).result.headOption
    ).map(_.map(rowToRecord))
  }
}

object PatchSetApplicationRepository extends DefaultJsonProtocol {
  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  /** One journaled edit (design.md D1) — the journal's OWN record shape, distinct from
   *  `EditOutcome` (the `/apply` wire response type). `targetKind`/`op` come from the original
   *  `Edit` (needed to pick the right per-kind inverse once detached from the request that
   *  produced this record); `priorState`/`resultingState`/`newId` are `EditOutcome`'s own fields,
   *  reused verbatim; `rawResultingConfig` is design.md D2a's panel-update-only raw config
   *  snapshot — `None` for every other kind/op. `inlineSources` (HEL-1493) is set only for a `pipeline`
   *  `create` edit: the inline root sources that apply created (empty when it created none), or `None` when they
   *  could not be recorded and for every row journaled before it existed (an absent field reads as `None`).
   *  `createdChildren` (HEL-1795) is likewise set only for a `pipeline` `create` edit. */
  final case class JournaledEdit(
      index: Int,
      targetKind: String,
      op: String,
      priorState: Option[JsValue],
      resultingState: Option[JsValue],
      newId: Option[String],
      rawResultingConfig: Option[JsValue],
      inlineSources: Option[Vector[JournaledInlineSource]] = None,
      createdChildren: Option[JournaledCreatedChildren] = None,
      createdDataset: Option[JournaledCreatedDataset] = None
  )

  /** HEL-1796: what a `dataSource` `create` edit made, read back from the database right after it returned:
   *  `rowsStampedAt` is the stored `data_sources.created_at` (the one value stamped on the source and on all its rows, never the
   *  in-memory instant), `declaredSchema` the stored `dataset_schema`. Undo refuses when rows were created after
   *  `rowsStampedAt`, an apply-era row was edited after it, or the live schema differs. `None` on a journal row written
   *  before it existed, or when the read-back failed (undo then uses `appliedAt`). */
  final case class JournaledCreatedDataset(rowsStampedAt: Option[Instant], declaredSchema: Option[JsValue])

  implicit object JournaledInstantFormat extends JsonFormat[Instant] {
    def write(i: Instant): JsValue = JsString(i.toString)
    def read(v: JsValue): Instant = v match {
      case JsString(s) => Instant.parse(s)
      case other       => deserializationError(s"expected an ISO-8601 instant, got $other")
    }
  }

  // Declared before `journaledEditFormat`, which uses it: a later declaration reads as null at runtime.
  implicit val journaledCreatedDatasetFormat: RootJsonFormat[JournaledCreatedDataset] = jsonFormat2(JournaledCreatedDataset.apply)

  /** HEL-1795: the ids of the pipeline steps and Outputs a `pipeline` `create` edit itself made (inline `steps` /
   *  `outputs`), read right after the create returns. Undo excuses exactly these ids when it checks that deleting the
   *  pipeline removes nothing the patch set did not create. `None` on a journal row written before it existed.
   *  HEL-1811: `rootIds` adds the ids of the roots the create made; `None` on a row written before it (undo then excuses a
   *  root by `created_at <= appliedAt`). */
  final case class JournaledCreatedChildren(stepIds: Vector[String], outputIds: Vector[String], rootIds: Option[Vector[String]] = None)

  // Declared before `journaledEditFormat`, which uses it: a later declaration reads as null at runtime.
  implicit val journaledCreatedChildrenFormat: RootJsonFormat[JournaledCreatedChildren] = jsonFormat3(JournaledCreatedChildren.apply)

  /** An inline root source a `pipeline` `create` edit created (HEL-1493): its id, and whether creating it also made an
   *  implicit "Auto:" Connector (a bare-`url` REST root). */
  final case class JournaledInlineSource(id: String, implicitConnector: Boolean, createdDataset: Option[JournaledCreatedDataset] = None)

  // Declared before `journaledEditFormat`, which uses it: a later declaration reads as null at runtime.
  implicit val journaledInlineSourceFormat: RootJsonFormat[JournaledInlineSource] = jsonFormat3(JournaledInlineSource.apply)

  implicit val journaledEditFormat: RootJsonFormat[JournaledEdit] = jsonFormat10(JournaledEdit.apply)

  implicit val journaledEditsColumnType: BaseColumnType[Vector[JournaledEdit]] =
    MappedColumnType.base[Vector[JournaledEdit], String](
      _.toJson.compactPrint,
      StoredJson.parse(_).convertTo[Vector[JournaledEdit]]
    )

  /** The repository-facing shape — value-class-typed, mirrors `AuthoringConversationRecord`'s
   *  role for `AuthoringConversationRepository`. Never crosses the HTTP boundary directly. */
  final case class PatchSetApplicationRecord(
      id: PatchSetApplicationId,
      ownerId: UserId,
      appliedAt: Instant,
      edits: Vector[JournaledEdit],
      createdAt: Instant
  )

  private[infrastructure] case class PatchSetApplicationRow(
      id: String,
      ownerId: UUID,
      appliedAt: Instant,
      edits: Vector[JournaledEdit],
      createdAt: Instant
  )

  private[infrastructure] class PatchSetApplicationTable(tag: Tag)
      extends Table[PatchSetApplicationRow](tag, "patch_set_applications") {
    def id        = column[String]("id", O.PrimaryKey)
    def ownerId   = column[UUID]("owner_id")
    def appliedAt = column[Instant]("applied_at")
    def edits     = column[Vector[JournaledEdit]]("edits")
    def createdAt = column[Instant]("created_at")

    def * = (id, ownerId, appliedAt, edits, createdAt).mapTo[PatchSetApplicationRow]
  }
}
