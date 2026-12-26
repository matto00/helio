package com.helio.infrastructure.persistence.sources

import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository}
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.ExecutionContext

/** HEL-2228: replaces a locked Connector row's secret with an EMPTY credential (exactly what create stores for `none`/`oauth2`, so the
 *  Connector does not turn pending), in the caller's transaction: insert -> repoint -> delete, the order the `ON DELETE RESTRICT`
 *  foreign key requires. The caller has already locked the row and decided, on its credential (`holdsSecretAction`), that a secret is
 *  bound. The replacement is encrypted only when this runs, so a write that retires nothing never depends on the encryption key. */
private[sources] final class ConnectorCredentialRetirement(credentialRepo: ConnectorCredentialRepository)(implicit ec: ExecutionContext) {

  import ConnectorRepository._

  private val table = TableQuery[ConnectorTable]

  def replaceWithEmpty(locked: ConnectorRow, name: String, user: AuthenticatedUser): DBIO[Unit] =
    locked.credentialId.fold(DBIO.successful(()): DBIO[Unit]) { oldUuid =>
      credentialRepo.insertAction(user.id, s"$name (Connector credential, auth kind changed)", "") match {
        case Left(err) => DBIO.failed(ConnectorCredentialEncryptionFailed(err))
        case Right((insertEmpty, emptyMeta)) =>
          for {
            _ <- insertEmpty
            _ <- table.filter(_.id === locked.id).map(_.credentialId).update(Some(UUID.fromString(emptyMeta.id.value)))
            _ <- credentialRepo.deleteAction(ConnectorCredentialId(oldUuid.toString))
          } yield ()
      }
    }
}
