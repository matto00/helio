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
 *  The Connector row is locked `FOR UPDATE` first; `retires` is evaluated against the LOCKED row's stored config and the credential
 *  id to delete is taken from that row, so a concurrent PATCH cannot make this retire a secret the stored config no longer marks as
 *  in use. When it does not retire (or the row is pending, no credential), the transaction is a plain config update: a pending
 *  Connector is never given a credential here (HEL-955 D4a). Any failure rolls back the update, the new row and the delete. The
 *  replacement is an EMPTY credential, exactly what create stores for `none`/`oauth2`, so the Connector does not turn pending. */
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
      user: AuthenticatedUser,
      retires: String => Boolean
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
              locked.credentialId match {
                case Some(oldUuid) if retires(locked.config) =>
                  for {
                    _       <- writeConfig
                    _       <- insertEmpty
                    _       <- row.map(_.credentialId).update(Some(UUID.fromString(emptyMeta.id.value)))
                    _       <- credentialRepo.deleteAction(ConnectorCredentialId(oldUuid.toString))
                    updated <- reread
                  } yield updated
                case _ => writeConfig.andThen(reread)
              }
          }
        ctx.withUserContext(user.id.value)(action)
    }
}
