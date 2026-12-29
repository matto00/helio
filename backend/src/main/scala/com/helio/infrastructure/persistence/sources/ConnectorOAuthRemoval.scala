package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.ConnectorCredentialId
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.ExecutionContext

/** HEL-2275 D8: removing a Connector's sign-in, as actions a caller composes into the transaction that already holds the Connector's row
 *  lock (re-key, change to `none`, delete, disconnect). The lock order is always the Connector row, then the grant row: the grant is locked
 *  before its token ids are read, so a renewal storing at that moment is either seen here or finds no grant. */
final class ConnectorOAuthRemoval(credentialRepo: ConnectorCredentialRepository)(implicit ec: ExecutionContext) {

  def states(connectorId: UUID): DBIO[Unit] = {
    val id = connectorId.toString
    sqlu"DELETE FROM connector_oauth_states WHERE connector_id = $id::uuid".map(_ => ())
  }

  /** The grant and both token rows. With `keepBoundTo`, a grant made for that binding stays. */
  def grant(connectorId: UUID, keepBoundTo: Option[String] = None): DBIO[Unit] = {
    val id = connectorId.toString
    sql"""SELECT bound_to, refresh_credential_id::text, access_credential_id::text
          FROM connector_oauth_grants WHERE connector_id = $id::uuid FOR UPDATE"""
      .as[(String, Option[String], Option[String])].headOption.flatMap {
        case Some((boundTo, refresh, access)) if !keepBoundTo.contains(boundTo) =>
          for {
            _ <- sqlu"DELETE FROM connector_oauth_grants WHERE connector_id = $id::uuid"
            _ <- credential(refresh)
            _ <- credential(access)
          } yield ()
        case _ => DBIO.successful(())
      }
  }

  def all(connectorId: UUID): DBIO[Unit] = states(connectorId).andThen(grant(connectorId))

  def credential(id: Option[String]): DBIO[Int] =
    id.fold[DBIO[Int]](DBIO.successful(0))(v => credentialRepo.deleteAction(ConnectorCredentialId(v)))
}
