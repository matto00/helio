package com.helio.infrastructure.persistence.sources

import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Owner-scoped Slick repository for the `connectors` table (HEL-821). `config` is
 *  stored as JSONB, mapped opaquely to a `String` at the Slick layer -- same
 *  convention as `DataSourceRepository.config`/`AlertRuleRepository.condition`.
 *
 *  The credential itself is never touched here beyond its id -- `create`/`delete`
 *  delegate to [[ConnectorCredentialRepository]] for the actual encrypted-secret
 *  lifecycle (design.md Decision 2). This repository never calls
 *  `ConnectorCredentialRepository.decryptForUse`. */
class ConnectorRepository(ctx: DbContext, credentialRepo: ConnectorCredentialRepository)(implicit
    ec: ExecutionContext
) {

  import ConnectorRepository._

  private val table = TableQuery[ConnectorTable]

  private val retirement = new ConnectorCredentialRetirement(ctx, credentialRepo)

  private def rowToDomain(row: ConnectorRow): Connector = toDomain(row)

  /** Two-transaction-plus-compensation create (design.md Decision 2).
   *  `ConnectorCredentialRepository.create` runs its own committed
   *  transaction and cannot be composed atomically with the `connectors`
   *  insert without modifying HEL-536 code (out of scope -- consume it as-is).
   *  So: encrypt+persist the credential first; if the subsequent `connectors`
   *  insert fails, best-effort compensate by deleting the just-created
   *  credential. If that compensating delete also fails, the orphaned
   *  `connector_credentials` row is left in place -- inert (nothing
   *  references it) and an accepted gap (a periodic reaper is a documented
   *  HEL-822+ follow-up, not built here).
   *
   *  `credential_id` passed to the `connectors` insert is ALWAYS the id this
   *  method just minted via `credentialRepo.create` -- never a caller-supplied
   *  value -- so a cross-tenant credential reference has no code path to
   *  occur through (Postgres FK validation bypasses RLS and cannot be relied
   *  on alone; see design.md Decision 2's load-bearing note). */
  def create(
      ownerId: UserId,
      name: String,
      kind: String,
      baseUrl: String,
      config: String,
      credentialPlaintext: String,
      credentialName: String
  ): Future[Connector] =
    credentialRepo.create(ownerId, credentialName, credentialPlaintext).flatMap { credentialMeta =>
      val id  = UUID.randomUUID()
      val now = Instant.now()
      val row = ConnectorRow(
        id           = id,
        ownerId      = UUID.fromString(ownerId.value),
        name         = name,
        kind         = kind,
        baseUrl      = baseUrl,
        config       = config,
        credentialId = Some(UUID.fromString(credentialMeta.id.value)),
        createdAt    = now,
        updatedAt    = now
      )
      ctx.withUserContext(ownerId.value)(table += row)
        .map(_ => rowToDomain(row))
        .recoverWith { case insertFailure =>
          // Best-effort compensation -- never surface this secondary failure
          // in place of the real cause, and never block on it succeeding.
          credentialRepo.delete(credentialMeta.id, ownerId).recover { case _ => false }
          Future.failed(insertFailure)
        }
    }

  /** HEL-955 design.md D1: mints a Connector with **no** credential row -- `credentialId` is
   *  `None`, `isPending` is `true`. Never calls `credentialRepo.create` -- a pending Connector
   *  is completed later via [[bindCredential]], reached only through the completion-token flow
   *  (`ConnectorCompletionService`), never through this method a second time. */
  def createPending(
      ownerId: UserId,
      name: String,
      kind: String,
      baseUrl: String,
      config: String
  ): Future[Connector] = {
    val id  = UUID.randomUUID()
    val now = Instant.now()
    val row = ConnectorRow(
      id           = id,
      ownerId      = UUID.fromString(ownerId.value),
      name         = name,
      kind         = kind,
      baseUrl      = baseUrl,
      config       = config,
      credentialId = None,
      createdAt    = now,
      updatedAt    = now,
      completedAt  = None,
      completedBy  = None
    )
    ctx.withUserContext(ownerId.value)(table += row).map(_ => rowToDomain(row))
  }

  /** HEL-955 design.md D3/task 4.3: mints the credential row (the SAME write path every other
   *  credential goes through -- `credentialRepo.create`, no second credential-write path). Kept
   *  separate from [[repointPendingCredential]] so the caller (`ConnectorCompletionService`) can
   *  consume the completion token BETWEEN encryption and the repoint -- encryption failure here
   *  propagates as a failed `Future` before any token is touched (task 4.3: "does not consume
   *  the token" on encryption failure). */
  def encryptCredential(ownerId: UserId, credentialName: String, credentialPlaintext: String) =
    credentialRepo.create(ownerId, credentialName, credentialPlaintext)

  /** HEL-955 design.md D3/D10: the ONLY place a Connector's `credential_id` transitions from
   *  `NULL` to non-null. Filtered on `id = ... AND credential_id IS NULL` so this can never
   *  re-bind an already-complete Connector -- defence in depth alongside the completion token's
   *  own single-use consumption, which the caller has already performed by the time this runs.
   *  Runs on the **privileged pool** -- reached only from the anonymous completion endpoint,
   *  which has no `app.current_user_id` to set (mirrors
   *  `ShareTokenRepository.findActiveByHash`'s justification). Returns `false` when the
   *  Connector no longer exists or is no longer pending; the caller compensates by deleting the
   *  just-minted credential row (never orphaning it) and treats this identically to "token
   *  invalid" so no oracle is created. */
  def repointPendingCredential(
      id: ConnectorId,
      credentialId: ConnectorCredentialId,
      completedBy: String
  ): Future[Boolean] = {
    val now = Instant.now()
    val action = table
      .filter(r => r.id === UUID.fromString(id.value) && r.credentialId.isEmpty)
      .map(r => (r.credentialId, r.completedAt, r.completedBy, r.updatedAt))
      .update((Some(UUID.fromString(credentialId.value)), Some(now), Some(completedBy), now))
    ctx.withSystemContext(action).map(_ > 0)
  }

  /** Best-effort compensation used by `ConnectorCompletionService` when a just-minted
   *  credential could not be repointed (token consumption raced, or the Connector vanished
   *  concurrently) -- never leaves an orphaned `connector_credentials` row. */
  def compensateDeleteCredential(credentialId: ConnectorCredentialId, ownerId: UserId): Future[Boolean] =
    credentialRepo.delete(credentialId, ownerId).recover { case _ => false }

  /** HEL-955 design.md D4a: unscoped lookup by id, no ownership check, runs under the
   *  privileged pool -- used ONLY by the completion flow, which has no authenticated session to
   *  scope by. Mirrors `findByIdInternal`'s existing justification exactly. */
  def findByIdUnscoped(id: ConnectorId): Future[Option[Connector]] =
    ctx.withSystemContext(table.filter(_.id === UUID.fromString(id.value)).result.headOption)
      .map(_.map(rowToDomain))

  /** HEL-955 design.md D9: owner-scoped Connectors matching a re-mint candidate's owner + kind
   *  (baseUrl/auth-shape comparison is done by the caller, `ConnectorCompletionService`, since
   *  normalization is a pure policy concern that does not belong in the persistence layer). */
  def findPendingByOwnerAndKind(ownerId: UserId, kind: String): Future[Vector[Connector]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    ctx.withUserContext(ownerId.value)(
      table.filter(r => r.ownerId === ownerUuid && r.kind === kind && r.credentialId.isEmpty)
        .sortBy(_.createdAt.desc)
        .result
    ).map(_.map(rowToDomain).toVector)
  }

  def findByIdOwned(id: ConnectorId, user: AuthenticatedUser): Future[Option[Connector]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      table.filter(r => r.id === UUID.fromString(id.value) && r.ownerId === ownerUuid).result.headOption
    ).map(_.map(rowToDomain))
  }

  /** HEL-822 design.md Decision 11: unscoped lookup — no ownership check, runs under the
   *  privileged pool. Used ONLY by the pipeline-execution path
   *  (`InProcessPipelineEngine`/`PipelineRunService`), mirroring
   *  `DataSourceRepository.findByIdInternal`'s existing, already-reviewed precedent — the
   *  pipeline itself is the access-control boundary for a run (`findByIdShared` already gates
   *  who may run it), not per-artifact ownership of every Connector the run happens to touch.
   *  Never used by `SourceService`/routes/`ConnectorEntityService`, which keep using
   *  `findByIdOwned`. */
  def findByIdInternal(id: ConnectorId): Future[Option[Connector]] =
    ctx.withSystemContext(table.filter(_.id === UUID.fromString(id.value)).result.headOption)
      .map(_.map(rowToDomain))

  // HEL-1022: most-recently-updated first, matching the page's default sort and the
  // "Updated" convention `PipelineRepository.listSummaries`/`DataSourceRepository.findAll`
  // now share -- a rename or config edit should resurface a connector without a run/create.
  def findAll(user: AuthenticatedUser): Future[Vector[Connector]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      table.filter(_.ownerId === ownerUuid).sortBy(_.updatedAt.desc).result
    ).map(_.map(rowToDomain).toVector)
  }

  /** Credential rotation (HEL-824 design.md Decision 1; made atomic by HEL-1338). Scoped by
   *  `findByIdOwned` first (not-found for another owner's Connector id, matching `update`/`delete`;
   *  pending Connectors are refused). The new secret is encrypted BEFORE any database work, so the
   *  no-master-key path fails with zero writes.
   *
   *  The rotation itself is ONE transaction under the caller's user context (RLS-enforced, never
   *  the privileged pool): lock-read the Connector's current `credential_id` (`FOR UPDATE`, first
   *  statement, so concurrent rotations serialise), insert the NEW credential row, repoint
   *  `credential_id`, then delete the OLD credential row (`connectors.credential_id` is
   *  `ON DELETE RESTRICT`, hence that order). The returned Future completes only after COMMIT, so
   *  the old credential is gone (unresolvable) whenever this reports success. Any failure,
   *  including the old-credential delete, rolls the whole rotation back: the Connector keeps its
   *  original, still-decryptable credential and no new row remains. A Connector deleted or
   *  made pending concurrently yields `Left(ConnectorRotationNotFound)` with nothing written. */
  def rotateCredential(
      id: ConnectorId,
      newCredentialPlaintext: String,
      credentialName: String,
      user: AuthenticatedUser
  ): Future[Either[ConnectorRotationRefusal, Connector]] =
    findByIdOwned(id, user).flatMap {
      case None => Future.successful(Left(ConnectorRotationNotFound))
      // HEL-955 design.md D4a: rotation is not completion -- refused against a pending
      // Connector so a credential can never be bound through a path that knows nothing about
      // completion tokens (which would leave an outstanding token live against a now-usable
      // Connector, exactly the open slot D3 exists to close). The caller (`ConnectorEntityService`)
      // maps this to a 400-class error naming the completion path.
      case Some(existing) if existing.isPending =>
        Future.successful(Left(ConnectorRotationPending))
      case Some(existing) =>
        credentialRepo.insertAction(user.id, credentialName, newCredentialPlaintext) match {
          case Left(err) => Future.failed(ConnectorCredentialEncryptionFailed(err))
          case Right((insertNew, newCredentialMeta)) =>
            val connectorUuid = UUID.fromString(id.value)
            val ownerUuid     = UUID.fromString(user.id.value)
            val now           = Instant.now()
            val newCredUuid   = UUID.fromString(newCredentialMeta.id.value)
            val rotation: DBIO[Either[ConnectorRotationRefusal, Connector]] =
              table.filter(r => r.id === connectorUuid && r.ownerId === ownerUuid).forUpdate.result.headOption.flatMap {
                case Some(locked) if locked.credentialId.isDefined =>
                  val oldCredentialId = ConnectorCredentialId(locked.credentialId.get.toString)
                  for {
                    _ <- insertNew
                    _ <- table.filter(_.id === connectorUuid).map(r => (r.credentialId, r.updatedAt)).update((Some(newCredUuid), now))
                    _ <- credentialRepo.deleteAction(oldCredentialId)
                  } yield Right(rowToDomain(locked).copy(credentialId = Some(newCredentialMeta.id), updatedAt = now)): Either[ConnectorRotationRefusal, Connector]
                case Some(_) =>
                  DBIO.successful(Left(ConnectorRotationPending): Either[ConnectorRotationRefusal, Connector])
                case None =>
                  DBIO.successful(Left(ConnectorRotationNotFound): Either[ConnectorRotationRefusal, Connector])
              }
            ctx.withUserContext(user.id.value)(rotation)
        }
    }

  /** Updates non-secret fields only (name/baseUrl/config) + updatedAt. Never
   *  touches `credential_id` -- rotation is a dedicated operation, see
   *  [[rotateCredential]] (HEL-824 design.md Decision 1). */
  def update(id: ConnectorId, name: String, baseUrl: String, config: String, updatedAt: Instant, user: AuthenticatedUser): Future[Option[Connector]] = {
    val action = table
      .filter(_.id === UUID.fromString(id.value))
      .map(r => (r.name, r.baseUrl, r.config, r.updatedAt))
      .update((name, baseUrl, config, updatedAt))
      .andThen(table.filter(_.id === UUID.fromString(id.value)).result.headOption)
      .map(_.map(rowToDomain))
    ctx.withUserContext(user.id.value)(action)
  }

  /** HEL-2228: [[update]] that also retires the old credential when `retires(<locked row's stored config>)` holds; see
   *  [[ConnectorCredentialRetirement]]. One transaction: any failure keeps the old config and the original credential. */
  def updateRetiringCredential(
      id: ConnectorId, name: String, baseUrl: String, config: String, updatedAt: Instant, user: AuthenticatedUser, retires: String => Boolean
  ): Future[Option[Connector]] =
    retirement.update(id, name, baseUrl, config, updatedAt, user, retires)

  /** Deletes a Connector and its associated credential, blocking (409-shaped,
   *  via the returned `Left`) when `dependentCount` reports a nonzero count
   *  of resources still referencing this Connector (design.md Decision 4).
   *  `dependentCount` defaults to always-zero since no referencing column
   *  exists in this ticket's scope (HEL-822 supplies the real implementation
   *  as its own collaborator, wired in at construction there -- no further
   *  change needed here).
   *
   *  HEL-1505: the Connector row and its credential row go in ONE user-context transaction, so a failure
   *  deleting the credential rolls the Connector delete back instead of orphaning the credential. The row is
   *  re-read and locked (`FOR UPDATE`, owner-scoped) inside that transaction and the credential id is taken
   *  from the LOCKED row, so a concurrent rotation serializes with this delete instead of leaving the new
   *  credential behind. A pending Connector (no credential) deletes alone; its outstanding completion tokens
   *  cascade (V103). */
  def delete(
      id: ConnectorId,
      user: AuthenticatedUser,
      dependentCount: ConnectorId => Future[Int] = _ => Future.successful(0)
  ): Future[Either[ConnectorHasDependents.type, Boolean]] =
    findByIdOwned(id, user).flatMap {
      case None => Future.successful(Right(false))
      case Some(_) =>
        dependentCount(id).flatMap {
          case n if n > 0 => Future.successful(Left(ConnectorHasDependents))
          case _ =>
            val connectorUuid = UUID.fromString(id.value)
            val ownerUuid     = UUID.fromString(user.id.value)
            def owned         = table.filter(r => r.id === connectorUuid && r.ownerId === ownerUuid)
            val deletion: DBIO[Either[ConnectorHasDependents.type, Boolean]] =
              owned.forUpdate.result.headOption.flatMap {
                case None => DBIO.successful(Right(false))
                case Some(locked) =>
                  for {
                    deleted <- owned.delete
                    _       <- locked.credentialId match {
                                 case Some(credUuid) if deleted > 0 => credentialRepo.deleteAction(ConnectorCredentialId(credUuid.toString))
                                 case _                             => DBIO.successful(0)
                               }
                  } yield Right(deleted > 0)
              }
            ctx.withUserContext(user.id.value)(deletion)
        }
    }
}

/** Marker for the 409 branch of [[ConnectorRepository.delete]] (design.md
 *  Decision 4) -- kept distinct from `ServiceError` so the repository layer
 *  stays HTTP-agnostic; the service layer maps this to
 *  `ServiceError.Conflict`. */
case object ConnectorHasDependents

/** Marker sealed trait for [[ConnectorRepository.rotateCredential]]'s refusal branches -- kept
 *  distinct from `ServiceError` so the repository layer stays HTTP-agnostic; the service layer
 *  maps each to its own HTTP status. */
sealed trait ConnectorRotationRefusal
case object ConnectorRotationNotFound extends ConnectorRotationRefusal

/** HEL-955 design.md D4a: rotation against a pending Connector is refused -- rotation is not
 *  completion (see `rotateCredential`'s doc comment). The service layer maps this to a
 *  400-class error naming the completion path. */
case object ConnectorRotationPending extends ConnectorRotationRefusal

object ConnectorRepository {
  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  implicit val jsonbStringType: BaseColumnType[String] =
    MappedColumnType.base[String, String](s => s, s => s)

  def toDomain(row: ConnectorRow): Connector =
    Connector(
      id           = ConnectorId(row.id.toString),
      ownerId      = UserId(row.ownerId.toString),
      name         = row.name,
      kind         = row.kind,
      baseUrl      = row.baseUrl,
      config       = row.config,
      credentialId = row.credentialId.map(id => ConnectorCredentialId(id.toString)),
      createdAt    = row.createdAt,
      updatedAt    = row.updatedAt,
      completedAt  = row.completedAt,
      completedBy  = row.completedBy
    )

  case class ConnectorRow(
      id: UUID,
      ownerId: UUID,
      name: String,
      kind: String,
      baseUrl: String,
      config: String,
      credentialId: Option[UUID],
      createdAt: Instant,
      updatedAt: Instant,
      completedAt: Option[Instant] = None,
      completedBy: Option[String] = None
  )

  class ConnectorTable(tag: Tag) extends Table[ConnectorRow](tag, "connectors") {
    def id           = column[UUID]("id", O.PrimaryKey)
    def ownerId      = column[UUID]("owner_id")
    def name         = column[String]("name")
    def kind         = column[String]("kind")
    def baseUrl      = column[String]("base_url")
    def config       = column[String]("config")(jsonbStringType)
    def credentialId = column[Option[UUID]]("credential_id")
    def createdAt    = column[Instant]("created_at")
    def updatedAt    = column[Instant]("updated_at")
    def completedAt  = column[Option[Instant]]("completed_at")
    def completedBy  = column[Option[String]]("completed_by")

    def * = (id, ownerId, name, kind, baseUrl, config, credentialId, createdAt, updatedAt, completedAt, completedBy).mapTo[ConnectorRow]
  }
}
