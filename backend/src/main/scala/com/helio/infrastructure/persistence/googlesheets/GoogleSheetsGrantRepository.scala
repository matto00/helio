package com.helio.infrastructure.persistence.googlesheets

import com.helio.domain.model.{ConnectorCredentialId, UserId}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import com.helio.infrastructure.persistence.DbContext
import slick.jdbc.PostgresProfile.api._

import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** A user's Sheets grant: pointers to two `connector_credentials` rows (never a token) plus expiry and scopes. */
final case class GoogleSheetsGrant(
    userId: UserId,
    refreshCredentialId: ConnectorCredentialId,
    accessCredentialId: Option[ConnectorCredentialId],
    accessExpiresAt: Option[Instant],
    scopes: String,
    createdAt: Instant,
    updatedAt: Instant
)

sealed trait GrantStoreOutcome
object GrantStoreOutcome {
  case object Stored   extends GrantStoreOutcome
  /** Two first grants raced on the user's primary key; this one rolled back whole and wrote nothing. */
  case object LostRace extends GrantStoreOutcome
}

/** HEL-492 D5/D5a: persistence of the Sheets grant (`google_sheets_grants`, V165).
 *
 *  Tokens live only as envelope-encrypted `connector_credentials` rows (names below), which are insert/delete only, so
 *  replacing a token is insert new, repoint the grant, delete old (C2: deleting the refresh credential first would cascade
 *  the grant away). Every mutation is ONE [[DbContext.withUserContext]] transaction whose first statement locks the user's
 *  grant row (`FOR UPDATE`), mirroring `ConnectorRepository.rotateCredential`, and it deletes exactly the credential ids it
 *  read under that lock. Encryption happens before the transaction opens: with no master key nothing is written. */
class GoogleSheetsGrantRepository(ctx: DbContext, credentials: ConnectorCredentialRepository)(implicit ec: ExecutionContext) {

  import GoogleSheetsGrantRepository._

  private val grants = TableQuery[GrantTable]

  def find(userId: UserId): Future[Option[GoogleSheetsGrant]] =
    ctx.withUserContext(userId.value)(grants.filter(_.userId === uuid(userId)).result.headOption).map(_.map(toGrant))

  /** Stores a freshly authorised grant, replacing any previous one (a re-grant). `LostRace` when a simultaneous first grant
   *  won the primary key. Fails with `ConnectorCredentialEncryptionFailed` (nothing written) when encryption does. */
  def storeGrant(
      userId: UserId,
      refreshToken: String,
      accessToken: String,
      accessExpiresAt: Instant,
      scopes: String
  ): Future[GrantStoreOutcome] =
    (credentials.insertAction(userId, RefreshName, refreshToken), credentials.insertAction(userId, AccessName, accessToken)) match {
      case (Left(err), _) => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case (_, Left(err)) => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case (Right((insertRefresh, refreshMeta)), Right((insertAccess, accessMeta))) =>
        val uid       = uuid(userId)
        val refreshId = UUID.fromString(refreshMeta.id.value)
        val accessId  = UUID.fromString(accessMeta.id.value)
        val now       = Instant.now()
        val action: DBIO[GrantStoreOutcome] =
          grants.filter(_.userId === uid).forUpdate.result.headOption.flatMap {
            case None =>
              (for {
                _ <- insertRefresh
                _ <- insertAccess
                _ <- grants += GrantRow(uid, refreshId, Some(accessId), Some(accessExpiresAt), scopes, now, now)
              } yield GrantStoreOutcome.Stored: GrantStoreOutcome)
            case Some(old) =>
              (for {
                _ <- insertRefresh
                _ <- insertAccess
                _ <- grants.filter(_.userId === uid)
                       .map(g => (g.refreshCredentialId, g.accessCredentialId, g.accessExpiresAt, g.scopes, g.updatedAt))
                       .update((refreshId, Some(accessId), Some(accessExpiresAt), scopes, now))
                _ <- deleteCredential(old.refreshCredentialId)
                _ <- deleteCredentials(old.accessCredentialId)
              } yield GrantStoreOutcome.Stored: GrantStoreOutcome)
          }
        ctx.withUserContext(userId.value)(action).recover {
          case e: SQLException if e.getSQLState == UniqueViolation => GrantStoreOutcome.LostRace
        }
    }

  /** Stores the result of a refresh that started from `startedFrom`: a new access token, and a rotated refresh token when
   *  Google returned one. Writes nothing and answers `false` when the grant is gone or no longer references `startedFrom`
   *  (a re-grant or a disconnect won the lock first); the caller still has its fresh token, just unpersisted. */
  def storeRefreshed(
      userId: UserId,
      startedFrom: ConnectorCredentialId,
      accessToken: String,
      accessExpiresAt: Instant,
      rotatedRefreshToken: Option[String]
  ): Future[Boolean] = {
    val rotated = rotatedRefreshToken.map(t => credentials.insertAction(userId, RefreshName, t))
    (credentials.insertAction(userId, AccessName, accessToken), rotated) match {
      case (Left(err), _)             => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case (_, Some(Left(err)))       => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case (Right((insertAccess, accessMeta)), rotatedInsert) =>
        val uid      = uuid(userId)
        val accessId = UUID.fromString(accessMeta.id.value)
        val newRefresh: Option[(DBIO[Int], UUID)] = rotatedInsert.collect { case Right((ins, meta)) => (ins, UUID.fromString(meta.id.value)) }
        val action: DBIO[Boolean] =
          grants.filter(_.userId === uid).forUpdate.result.headOption.flatMap {
            case Some(locked) if locked.refreshCredentialId.toString == startedFrom.value =>
              (for {
                _ <- insertAccess
                _ <- newRefresh.fold[DBIO[Int]](DBIO.successful(0))(_._1)
                _ <- grants.filter(_.userId === uid)
                       .map(g => (g.refreshCredentialId, g.accessCredentialId, g.accessExpiresAt, g.updatedAt))
                       .update((newRefresh.fold(locked.refreshCredentialId)(_._2), Some(accessId), Some(accessExpiresAt), Instant.now()))
                _ <- deleteCredentials(locked.accessCredentialId)
                _ <- if (newRefresh.isDefined) deleteCredential(locked.refreshCredentialId) else DBIO.successful(0)
              } yield true)
            case _ => DBIO.successful(false)
          }
        ctx.withUserContext(userId.value)(action)
    }
  }

  /** Removes the user's grant and both credential rows. `false` when there was none. */
  def remove(userId: UserId): Future[Boolean] = removeWhere(userId, _ => true)

  /** Removes the grant only if it still references `refreshCredentialId` (an `invalid_grant` answer to that refresh token
   *  must not take out a newer grant a re-consent just stored). */
  def removeIfRefreshCredential(userId: UserId, refreshCredentialId: ConnectorCredentialId): Future[Boolean] =
    removeWhere(userId, _.refreshCredentialId.toString == refreshCredentialId.value)

  /** HEL-2331: takes the one check of a refused token the grant allows in 10 minutes. `true` when the grant still references
   *  `accessCredentialId` and was neither stored, refreshed nor claimed in that time. One conditional `UPDATE` judged by the database clock,
   *  so of two instances that see the same refusal one gets `true`. It moves `updated_at`, which every connect and refresh writes too. */
  def claimRefusalCheck(userId: UserId, accessCredentialId: ConnectorCredentialId): Future[Boolean] =
    ctx.withUserContext(userId.value)(
      sqlu"""UPDATE google_sheets_grants SET updated_at = now()
             WHERE user_id = ${userId.value}::uuid AND access_credential_id = ${accessCredentialId.value}::uuid
               AND updated_at <= now() - interval '10 minutes'"""
    ).map(_ == 1)

  private def removeWhere(userId: UserId, matches: GrantRow => Boolean): Future[Boolean] = {
    val uid = uuid(userId)
    val action: DBIO[Boolean] =
      grants.filter(_.userId === uid).forUpdate.result.headOption.flatMap {
        case Some(locked) if matches(locked) =>
          for {
            _ <- grants.filter(_.userId === uid).delete
            _ <- deleteCredentials(locked.accessCredentialId)
            _ <- deleteCredential(locked.refreshCredentialId)
          } yield true
        case _ => DBIO.successful(false)
      }
    ctx.withUserContext(userId.value)(action)
  }

  private def deleteCredential(id: UUID): DBIO[Int] = credentials.deleteAction(ConnectorCredentialId(id.toString))

  private def deleteCredentials(id: Option[UUID]): DBIO[Int] = id.fold[DBIO[Int]](DBIO.successful(0))(deleteCredential)
}

object GoogleSheetsGrantRepository {

  /** `connector_credentials.name` of the two token rows (HEL-492 D5). A future credentials list route filters on this prefix. */
  val RefreshName: String = "google-sheets:refresh"
  val AccessName: String  = "google-sheets:access"

  private val UniqueViolation = "23505"

  // The same Instant <-> Timestamp mapping `connector_credentials` uses.
  private implicit val instantType: BaseColumnType[Instant] = ConnectorCredentialRepository.instantColumnType

  private def uuid(userId: UserId): UUID = UUID.fromString(userId.value)

  private final case class GrantRow(
      userId: UUID,
      refreshCredentialId: UUID,
      accessCredentialId: Option[UUID],
      accessExpiresAt: Option[Instant],
      scopes: String,
      createdAt: Instant,
      updatedAt: Instant
  )

  private class GrantTable(tag: Tag) extends Table[GrantRow](tag, "google_sheets_grants") {
    def userId              = column[UUID]("user_id", O.PrimaryKey)
    def refreshCredentialId = column[UUID]("refresh_credential_id")
    def accessCredentialId  = column[Option[UUID]]("access_credential_id")
    def accessExpiresAt     = column[Option[Instant]]("access_expires_at")
    def scopes              = column[String]("scopes")
    def createdAt           = column[Instant]("created_at")
    def updatedAt           = column[Instant]("updated_at")
    def * = (userId, refreshCredentialId, accessCredentialId, accessExpiresAt, scopes, createdAt, updatedAt) <> (GrantRow.tupled, GrantRow.unapply)
  }

  private def toGrant(row: GrantRow): GoogleSheetsGrant =
    GoogleSheetsGrant(
      userId              = UserId(row.userId.toString),
      refreshCredentialId = ConnectorCredentialId(row.refreshCredentialId.toString),
      accessCredentialId  = row.accessCredentialId.map(id => ConnectorCredentialId(id.toString)),
      accessExpiresAt     = row.accessExpiresAt,
      scopes              = row.scopes,
      createdAt           = row.createdAt,
      updatedAt           = row.updatedAt
    )
}
