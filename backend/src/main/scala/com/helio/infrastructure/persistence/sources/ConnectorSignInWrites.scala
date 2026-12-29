package com.helio.infrastructure.persistence.sources

import com.helio.domain.connectors.{AuthorizationCodeSettings, ConnectorAuthShape, SecretDestination, SignInBinding, SignInSettings}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** What a PATCH or a re-key was checked against (HEL-595 D5): the fields that decide where the stored secret is sent. */
final case class SignInState(authType: String, settings: Option[SignInSettings], baseUrl: String, pending: Boolean)

sealed trait SignInWriteRefusal
case object SignInRowNotFound extends SignInWriteRefusal

/** The locked row no longer is what the request was checked against; nothing was written. */
case object SignInRowChanged extends SignInWriteRefusal

/** A personal access token cannot move an address of a stored secret to another origin. */
case object SignInMoveByToken extends SignInWriteRefusal

object ConnectorSignInWrites {
  /** True when `next` is another destination than `stored` for a secret: another text on another origin. */
  def movesOrigin(stored: String, next: String): Boolean = next != stored && !SecretDestination.sameOrigin(stored, next)

  /** True when an address of `next` is another destination than its counterpart in `stored` (or `stored` has none). */
  def movesAnAddress(stored: Option[SignInSettings], next: SignInSettings): Boolean =
    stored.filter(_.authType == next.authType).forall(now => now.addresses.zip(next.addresses).exists { case (a, b) => movesOrigin(a, b) })
}

/** HEL-595 D5 and HEL-2275 D8: the writes to a Connector that signs in at a token URL. Each runs in one user-context transaction that locks
 *  the row, compares it with what the request was checked against, and writes only if they still agree, so a secret is never bound to, or
 *  left with, a destination its owner did not check. A write that ends a sign-in removes its states, grant and tokens in the same one. */
final class ConnectorSignInWrites(ctx: DbContext, credentialRepo: ConnectorCredentialRepository)(implicit ec: ExecutionContext) {

  import ConnectorRepository._

  private val table      = TableQuery[ConnectorTable]
  private val retirement = new ConnectorCredentialRetirement(credentialRepo)
  private val signIns    = new ConnectorOAuthRemoval(credentialRepo)

  /** Replaces the locked row's secret with an empty credential when it holds one. */
  private def retireSecret(locked: ConnectorRow, name: String, user: AuthenticatedUser): DBIO[Unit] =
    locked.credentialId.fold(DBIO.successful(()): DBIO[Unit]) { bound =>
      credentialRepo.holdsSecretAction(ConnectorCredentialId(bound.toString)).flatMap {
        case true  => retirement.replaceWithEmpty(locked, name, user)
        case false => DBIO.successful(())
      }
    }

  private def lock(id: ConnectorId, user: AuthenticatedUser) = {
    val connectorUuid = UUID.fromString(id.value)
    val ownerUuid     = UUID.fromString(user.id.value)
    table.filter(r => r.id === connectorUuid && r.ownerId === ownerUuid).forUpdate.result.headOption
  }

  private def agrees(locked: ConnectorRow, expected: SignInState, sameBaseUrl: (String, String) => Boolean): Boolean = {
    val shape = ConnectorAuthShape.parse(locked.config)
    shape.authType == expected.authType && shape.signInSettings == expected.settings && locked.credentialId.isEmpty == expected.pending &&
    (locked.baseUrl == expected.baseUrl || sameBaseUrl(expected.baseUrl, locked.baseUrl))
  }

  /** A PATCH. `name`, `baseUrl` and `config` not given keep the locked row's. `retire` (a change to `none`) deletes the bound secret, and
   *  any sign-in, in the same transaction. The base URL counts as unchanged while its origin is. */
  def patch(
      id: ConnectorId,
      name: Option[String],
      baseUrl: Option[String],
      config: Option[String],
      updatedAt: Instant,
      expected: SignInState,
      retire: Boolean,
      user: AuthenticatedUser
  ): Future[Either[SignInWriteRefusal, Connector]] = {
    def write(locked: ConnectorRow): DBIO[Either[SignInWriteRefusal, Connector]] = {
      val row     = table.filter(_.id === locked.id)
      val newName = name.getOrElse(locked.name)
      for {
        _ <- row.map(r => (r.name, r.baseUrl, r.config, r.updatedAt))
          .update((newName, baseUrl.getOrElse(locked.baseUrl), config.getOrElse(locked.config), updatedAt))
        _       <- if (retire) signIns.all(locked.id).andThen(retireSecret(locked, newName, user)) else DBIO.successful(())
        updated <- row.result.head
      } yield Right(toDomain(updated))
    }
    val action: DBIO[Either[SignInWriteRefusal, Connector]] = lock(id, user).flatMap {
      case None                                                                    => DBIO.successful(Left(SignInRowNotFound))
      case Some(locked) if !agrees(locked, expected, SecretDestination.sameOrigin) => DBIO.successful(Left(SignInRowChanged))
      case Some(locked)                                                            => write(locked)
    }
    ctx.withUserContext(user.id.value)(action)
  }

  private def movesAnAddress(locked: ConnectorRow, newBaseUrl: Option[String], newSettings: Option[SignInSettings]): Boolean =
    newBaseUrl.exists(ConnectorSignInWrites.movesOrigin(locked.baseUrl, _)) ||
      newSettings.exists(ConnectorSignInWrites.movesAnAddress(ConnectorAuthShape.parse(locked.config).signInSettings, _))

  /** HEL-2275: every open state goes; the grant stays only while the addresses it was made for are unchanged. */
  private def endedByRekey(connectorId: UUID, settings: Option[SignInSettings], baseUrl: String): DBIO[Unit] =
    settings match {
      case Some(code: AuthorizationCodeSettings) =>
        signIns.states(connectorId).andThen(signIns.grant(connectorId, keepBoundTo = Some(SignInBinding.of(code, baseUrl))))
      case _ => DBIO.successful(())
    }

  /** A new secret, with a new base URL and settings when given: written with the old secret's deletion in one transaction, on the locked row.
   *  The new config is the locked row's with only the block replaced, so a header edit made meanwhile is kept. `expected` holds the addresses
   *  the caller saw; a token's move is refused before they are compared, as it may not make it whether or not its view is current. */
  def rekey(
      id: ConnectorId,
      newSecret: String,
      newBaseUrl: Option[String],
      newSettings: Option[SignInSettings],
      expected: SignInState,
      user: AuthenticatedUser
  ): Future[Either[SignInWriteRefusal, Connector]] =
    credentialRepo.insertAction(user.id, "Connector credential (rotated)", newSecret) match {
      case Left(err) => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case Right((insertNew, meta)) =>
        val now = Instant.now()
        val rotation: DBIO[Either[SignInWriteRefusal, Connector]] = lock(id, user).flatMap {
          case None => DBIO.successful(Left(SignInRowNotFound))
          case Some(locked) if user.tokenId.isDefined && movesAnAddress(locked, newBaseUrl, newSettings) =>
            DBIO.successful(Left(SignInMoveByToken))
          // The exact base URL: the secret is bound to what was validated, not to any path on its origin.
          case Some(locked) if !agrees(locked, expected, _ == _) || locked.credentialId.isEmpty => DBIO.successful(Left(SignInRowChanged))
          case Some(locked) =>
            val config   = newSettings.fold(locked.config)(s => JsObject(StoredJson.parse(locked.config).asJsObject.fields + (s.configKey -> s.toJson)).compactPrint)
            val baseUrl  = newBaseUrl.getOrElse(locked.baseUrl)
            val settings = newSettings.orElse(ConnectorAuthShape.parse(locked.config).signInSettings)
            val row      = table.filter(_.id === locked.id)
            for {
              _ <- insertNew
              _ <- row.map(r => (r.baseUrl, r.config, r.credentialId, r.updatedAt))
                     .update((baseUrl, config, Some(UUID.fromString(meta.id.value)), now))
              _ <- credentialRepo.deleteAction(ConnectorCredentialId(locked.credentialId.get.toString))
              _ <- endedByRekey(locked.id, settings, baseUrl)
              updated <- row.result.head
            } yield Right(toDomain(updated))
        }
        ctx.withUserContext(user.id.value)(rotation)
    }
}
