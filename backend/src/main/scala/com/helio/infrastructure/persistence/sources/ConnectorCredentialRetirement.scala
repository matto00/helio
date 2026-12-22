package com.helio.infrastructure.persistence.sources

import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** HEL-2228: the update that retires a Connector's old credential, in ONE user-context transaction (mirrors `rotateCredential`'s
 *  insert -> repoint -> delete order, which the `ON DELETE RESTRICT` foreign key requires).
 *
 *  Called only when the new config names `none`/`oauth2`. The Connector row is locked `FOR UPDATE` first, and the credential id to
 *  delete comes from that row. Whether a secret is bound is decided on the locked row's credential itself (`holdsSecretAction`), not
 *  from the stored `authType`: create accepts a non-empty credential under a missing, `none` or unknown kind (HEL-2228 D1b). A
 *  Connector already bound to an empty credential, or a pending one (no credential), gets a plain config update, so editing an
 *  empty `none`/`oauth2` connector churns no credential row and a pending Connector is never given one (HEL-955 D4a). Any failure
 *  rolls back the update, the new row and the delete. The replacement is an EMPTY credential, exactly what create stores for
 *  `none`/`oauth2`, so the Connector does not turn pending. */
private[sources] final class ConnectorCredentialRetirement(ctx: DbContext, credentialRepo: ConnectorCredentialRepository)(implicit
    ec: ExecutionContext
) {

  import ConnectorRepository._

  private val table = TableQuery[ConnectorTable]

  def update(
      id: ConnectorId,
      name: String,
      baseUrl: String,
      config: String,
      updatedAt: Instant,
      user: AuthenticatedUser
  ): Future[Option[Connector]] =
    credentialRepo.insertAction(user.id, s"$name (Connector credential, auth kind changed)", "") match {
      case Left(err) => Future.failed(ConnectorCredentialEncryptionFailed(err))
      case Right((insertEmpty, emptyMeta)) =>
        val connectorUuid = UUID.fromString(id.value)
        val ownerUuid     = UUID.fromString(user.id.value)
        def row           = table.filter(_.id === connectorUuid)
        val writeConfig   = row.map(r => (r.name, r.baseUrl, r.config, r.updatedAt)).update((name, baseUrl, config, updatedAt))
        val reread        = row.result.head.map(r => Option(toDomain(r)))
        val action: DBIO[Option[Connector]] =
          table.filter(r => r.id === connectorUuid && r.ownerId === ownerUuid).forUpdate.result.headOption.flatMap {
            case None => DBIO.successful(None)
            case Some(locked) =>
              val plain = writeConfig.andThen(reread)
              locked.credentialId match {
                case None => plain
                case Some(oldUuid) =>
                  credentialRepo.holdsSecretAction(ConnectorCredentialId(oldUuid.toString)).flatMap {
                    case false => plain
                    case true =>
                      for {
                        _       <- writeConfig
                        _       <- insertEmpty
                        _       <- row.map(_.credentialId).update(Some(UUID.fromString(emptyMeta.id.value)))
                        _       <- credentialRepo.deleteAction(ConnectorCredentialId(oldUuid.toString))
                        updated <- reread
                      } yield updated
                  }
              }
          }
        ctx.withUserContext(user.id.value)(action)
    }
}
