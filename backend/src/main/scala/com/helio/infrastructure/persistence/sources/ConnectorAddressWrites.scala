package com.helio.infrastructure.persistence.sources

import com.helio.domain.connectors.{ConnectorCredentialUse, SecretDestination}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Why [[ConnectorAddressWrites.patch]] wrote nothing. */
sealed trait ConnectorUpdateRefusal
case object ConnectorUpdateNotFound extends ConnectorUpdateRefusal
/** A pending Connector keeps its origin: its completion link was made for that address. */
case object ConnectorMovePending    extends ConnectorUpdateRefusal
/** A personal access token cannot move a Connector that has a stored credential. */
case object ConnectorMoveByToken    extends ConnectorUpdateRefusal
/** The credential has to be entered again; `storedOrigin` is printable. */
final case class ConnectorMoveNeedsCredential(storedOrigin: String) extends ConnectorUpdateRefusal

/** HEL-2274: the two writes that can change where a Connector's credential is sent, each in ONE user-context transaction that locks
 *  the row (`FOR UPDATE`, owner-scoped) first and decides on what that row holds. Any failure rolls the whole write back. */
private[sources] final class ConnectorAddressWrites(ctx: DbContext, credentialRepo: ConnectorCredentialRepository)(implicit
    ec: ExecutionContext
) {

  import ConnectorRepository._

  private val table      = TableQuery[ConnectorTable]
  private val retirement = new ConnectorCredentialRetirement(credentialRepo)

  private def owned(id: ConnectorId, user: AuthenticatedUser) = {
    val connectorUuid = UUID.fromString(id.value)
    val ownerUuid     = UUID.fromString(user.id.value)
    table.filter(r => r.id === connectorUuid && r.ownerId === ownerUuid)
  }

  /** Whether a real secret is bound, decided on the credential itself: create accepts one under any auth type. */
  private def holdsSecret(credentialId: Option[UUID]): DBIO[Boolean] =
    credentialId.fold(DBIO.successful(false): DBIO[Boolean])(c => credentialRepo.holdsSecretAction(ConnectorCredentialId(c.toString)))

  /** Writes only the fields named (`None` keeps what the locked row holds). A move to another origin is refused while a secret is
   *  bound, unless the config after the edit uses none; a bound secret is retired whenever such a config is sent (HEL-2228) or the
   *  Connector moves under one. */
  def patch(
      id: ConnectorId,
      name: Option[String],
      baseUrl: Option[String],
      config: Option[String],
      updatedAt: Instant,
      user: AuthenticatedUser
  ): Future[Either[ConnectorUpdateRefusal, Connector]] = {
    def row = table.filter(_.id === UUID.fromString(id.value))

    def write(locked: ConnectorRow, retire: Boolean): DBIO[Either[ConnectorUpdateRefusal, Connector]] =
      for {
        _ <- row
          .map(r => (r.name, r.baseUrl, r.config, r.updatedAt))
          .update((name.getOrElse(locked.name), baseUrl.getOrElse(locked.baseUrl), config.getOrElse(locked.config), updatedAt))
        _ <- if (retire) retirement.replaceWithEmpty(locked, name.getOrElse(locked.name), user) else DBIO.successful(())
        updated <- row.result.head
      } yield Right(toDomain(updated))

    def refuse(refusal: ConnectorUpdateRefusal): DBIO[Either[ConnectorUpdateRefusal, Connector]] = DBIO.successful(Left(refusal))

    val action = owned(id, user).forUpdate.result.headOption.flatMap {
      case None => refuse(ConnectorUpdateNotFound)
      case Some(locked) =>
        val moves = baseUrl.exists(next => next != locked.baseUrl && !SecretDestination.sameOrigin(locked.baseUrl, next))
        val secretFree = Try(StoredJson.parse(config.getOrElse(locked.config)).asJsObject).toOption
          .exists(ConnectorCredentialUse.namesSecretFreeKind)
        val mayRetire = secretFree && (config.isDefined || moves)
        if (moves && locked.credentialId.isEmpty) refuse(ConnectorMovePending)
        else {
          val bound = if (moves || mayRetire) holdsSecret(locked.credentialId) else DBIO.successful(false)
          bound.flatMap {
            case true if moves && !secretFree =>
              refuse(
                if (user.tokenId.isDefined) ConnectorMoveByToken
                else ConnectorMoveNeedsCredential(SecretDestination.describe(locked.baseUrl))
              )
            case held => write(locked, retire = held && mayRetire)
          }
        }
    }
    ctx.withUserContext(user.id.value)(action)
  }

  /** Credential rotation (HEL-824; atomic since HEL-1338), optionally with a new base URL. The secret is encrypted before any database
   *  work, so the no-master-key path fails with zero writes. On the locked row, the base URL must still be `expectedBaseUrl` (the one
   *  the caller saw, or else the one the request was checked against); then insert the new credential, repoint (and move), delete the old one (`ON DELETE RESTRICT`,
   *  hence that order). */
  def rotate(
      id: ConnectorId,
      newCredentialPlaintext: String,
      credentialName: String,
      user: AuthenticatedUser,
      expectedBaseUrl: String,
      newBaseUrl: Option[String]
  ): Future[Either[ConnectorRotationRefusal, Connector]] =
    credentialRepo.insertAction(user.id, credentialName, newCredentialPlaintext) match {
      case Left(err) => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case Right((insertNew, newMeta)) =>
        def refuse(refusal: ConnectorRotationRefusal): DBIO[Either[ConnectorRotationRefusal, Connector]] = DBIO.successful(Left(refusal))

        def write(locked: ConnectorRow, oldUuid: UUID): DBIO[Either[ConnectorRotationRefusal, Connector]] = {
          val moved = locked.copy(
            baseUrl      = newBaseUrl.getOrElse(locked.baseUrl),
            credentialId = Some(UUID.fromString(newMeta.id.value)),
            updatedAt    = Instant.now()
          )
          for {
            _ <- insertNew
            _ <- table.filter(_.id === locked.id).map(r => (r.baseUrl, r.credentialId, r.updatedAt))
              .update((moved.baseUrl, moved.credentialId, moved.updatedAt))
            _ <- credentialRepo.deleteAction(ConnectorCredentialId(oldUuid.toString))
          } yield Right(toDomain(moved))
        }

        val action = owned(id, user).forUpdate.result.headOption.flatMap {
          case None => refuse(ConnectorRotationNotFound)
          case Some(locked) =>
            locked.credentialId match {
              case None => refuse(ConnectorRotationPending)
              case Some(oldUuid) =>
                // A token's move is refused before the address is compared: it may not make it whether or not its view is current.
                val movesByToken = user.tokenId.isDefined &&
                  newBaseUrl.exists(next => next != locked.baseUrl && !SecretDestination.sameOrigin(locked.baseUrl, next))
                (if (movesByToken) holdsSecret(locked.credentialId) else DBIO.successful(false)).flatMap {
                  case true                                        => refuse(ConnectorRotationByToken)
                  case false if locked.baseUrl != expectedBaseUrl => refuse(ConnectorRotationRowChanged)
                  case false                                       => write(locked, oldUuid)
                }
            }
        }
        ctx.withUserContext(user.id.value)(action)
    }
}
