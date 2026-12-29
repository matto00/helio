package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.{ConnectorCredentialId, ConnectorId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialEncryptionFailed, ConnectorCredentialRepository, IssuedGrantState, OAuthStateValues}
import com.helio.services.auth.OAuthStateStore
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** A Connector's sign-in as one read saw it. Every time rule is judged by the DATABASE clock, in the query, so two instances never
 *  disagree. No token is here, only pointers. */
final case class ConnectorGrant(
    connectorId: String,
    boundTo: String,
    generation: UUID,
    refreshCredentialId: Option[UUID],
    // `None`: the sign-in has ended.
    accessCredentialId: Option[UUID],
    renewalDue: Boolean,
    expired: Boolean,
    leaseId: Option[UUID],
    leaseLive: Boolean,
    refused: Boolean,
    signedInAt: Instant
)

/** A state spent by its callback. */
final case class SpentState(connectorId: ConnectorId, boundTo: String, codeVerifier: String) {
  override def toString: String = "SpentState(<redacted>)"
}

/** The new credential rows of one exchange or refresh, encrypted ONCE: every attempt to store them writes the same ids, so an attempt can
 *  tell that an earlier one committed although its reply was lost. */
final class PreparedSignInTokens(val generation: UUID, val refreshId: Option[UUID], val accessId: UUID, val insert: DBIO[Unit]) {
  override def toString: String = "PreparedSignInTokens(<redacted>)"
}

/** Seconds from now until a stored token is renewed and until it expires; both `None` when the provider named no lifetime. */
final case class TokenTimes(renewInSeconds: Option[Double], expiresInSeconds: Option[Double])

/** HEL-2275 D3 to D6: `connector_oauth_states` and `connector_oauth_grants` (V177) and the `connector_credentials` rows a grant points at.
 *  Everything runs in the Connector owner's RLS context. No method holds a transaction across a call to the provider. */
class ConnectorOAuthRepository(ctx: DbContext, credentials: ConnectorCredentialRepository)(implicit ec: ExecutionContext) {

  import ConnectorOAuthRepository._
  import OAuthStateValues.jdbc

  private val removal = new ConnectorOAuthRemoval(credentials)

  /** A single-use state for this user and Connector, valid for [[OAuthStateStore.TtlSeconds]]; the user's expired rows are pruned. */
  def issueState(userId: UserId, connectorId: ConnectorId, boundTo: String): Future[IssuedGrantState] = {
    val issued = OAuthStateValues.issue()
    val uid    = userId.value
    val insert = jdbc(
      """INSERT INTO connector_oauth_states (state, user_id, connector_id, bound_to, code_verifier, expires_at)
         VALUES (?, ?::uuid, ?::uuid, ?, ?, now() + interval '1 second' * ?)"""
    ) { statement =>
      statement.setString(1, issued.state)
      statement.setString(2, uid)
      statement.setString(3, connectorId.value)
      statement.setString(4, boundTo)
      statement.setString(5, issued.codeVerifier)
      statement.setLong(6, OAuthStateStore.TtlSeconds.toLong)
      statement.executeUpdate()
    }
    val action = sqlu"DELETE FROM connector_oauth_states WHERE user_id = $uid::uuid AND expires_at <= now()" andThen insert
    ctx.withUserContext(uid)(action).map(_ => issued)
  }

  /** Spends `state` for `userId` in one `DELETE ... RETURNING`: a foreign, expired or spent one matches nothing and is left as it was. */
  def consumeState(userId: UserId, state: String): Future[Option[SpentState]] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      jdbc("""DELETE FROM connector_oauth_states WHERE state = ? AND user_id = ?::uuid AND expires_at > now()
              RETURNING connector_id::text, bound_to, code_verifier""") { statement =>
        statement.setString(1, state)
        statement.setString(2, uid)
        val result = statement.executeQuery()
        if (result.next()) Some(SpentState(ConnectorId(result.getString(1)), result.getString(2), result.getString(3))) else None
      }
    )
  }

  def find(owner: UserId, connectorId: ConnectorId): Future[Option[ConnectorGrant]] = {
    val id = connectorId.value
    ctx.withUserContext(owner.value)(sql"#$SelectGrants WHERE connector_id = $id::uuid".as[ConnectorGrant]).map(_.headOption)
  }

  /** All of the caller's grants, by Connector id. */
  def findAll(owner: UserId): Future[Map[String, ConnectorGrant]] = {
    val uid = owner.value
    ctx.withUserContext(uid)(sql"#$SelectGrants WHERE user_id = $uid::uuid".as[ConnectorGrant])
      .map(_.map(g => g.connectorId -> g).toMap)
  }

  /** The decrypted token of one credential row, read as its owner; `None` when the grant changed and the row is gone. */
  def readToken(owner: UserId, credentialId: UUID): Future[Option[String]] =
    credentials.decryptForUse(ConnectorCredentialId(credentialId.toString), owner)

  /** Encrypts before any transaction opens: with no master key nothing is written. */
  def prepare(owner: UserId, accessToken: String, refreshToken: Option[String]): Either[Throwable, PreparedSignInTokens] = {
    def encrypted(name: String, token: String): Either[Throwable, (DBIO[Int], UUID)] =
      credentials.insertAction(owner, name, token).left.map(ConnectorCredentialEncryptionFailed(_))
        .map { case (action, meta) => action -> UUID.fromString(meta.id.value) }

    for {
      access  <- encrypted(AccessName, accessToken)
      refresh <- refreshToken.fold[Either[Throwable, Option[(DBIO[Int], UUID)]]](Right(None))(t => encrypted(RefreshName, t).map(Some(_)))
    } yield new PreparedSignInTokens(UUID.randomUUID(), refresh.map(_._2), access._2,
      access._1.andThen(refresh.fold[DBIO[Int]](DBIO.successful(0))(_._1)).map(_ => ()))
  }

  /** Stores a new sign-in, replacing any earlier one, on the locked Connector row. `stillBoundTo` computes the binding of that row; when it
   *  is not the one the state was issued for, nothing is written and the answer is `false`. */
  def storeSignIn(owner: UserId, connectorId: ConnectorId, tokens: PreparedSignInTokens, times: TokenTimes, boundTo: String,
      stillBoundTo: (String, String) => Option[String]): Future[Boolean] = {
    val uid = owner.value
    val id  = connectorId.value
    val action: DBIO[Boolean] = lockConnector(uid, id).flatMap {
      case Some((baseUrl, config)) if stillBoundTo(baseUrl, config).contains(boundTo) =>
        for {
          _ <- removal.grant(UUID.fromString(id))
          _ <- tokens.insert
          _ <- sqlu"""INSERT INTO connector_oauth_grants (connector_id, user_id, bound_to, generation, refresh_credential_id,
                        access_credential_id, renew_at, expires_at)
                      VALUES ($id::uuid, $uid::uuid, $boundTo, ${tokens.generation.toString}::uuid, ${tokens.refreshId.map(_.toString)}::uuid,
                        ${tokens.accessId.toString}::uuid, now() + interval '1 second' * ${times.renewInSeconds},
                        now() + interval '1 second' * ${times.expiresInSeconds})"""
        } yield true
      case _ => DBIO.successful(false)
    }
    ctx.withUserContext(uid)(action)
  }

  /** Takes the refresh lease for 30 s, only while the grant still holds `generation` and no unexpired lease exists. */
  def claimRefresh(owner: UserId, connectorId: ConnectorId, generation: UUID, leaseId: UUID): Future[Boolean] = {
    val id = connectorId.value
    update(owner)(
      sqlu"""UPDATE connector_oauth_grants SET refresh_lease_id = ${leaseId.toString}::uuid, refresh_lease_until = now() + interval '30 seconds'
             WHERE connector_id = $id::uuid AND generation = ${generation.toString}::uuid
               AND (refresh_lease_until IS NULL OR refresh_lease_until <= now())""")
  }

  def releaseRefresh(owner: UserId, connectorId: ConnectorId, leaseId: UUID): Future[Unit] = {
    val id = connectorId.value
    update(owner)(
      sqlu"""UPDATE connector_oauth_grants SET refresh_lease_id = NULL, refresh_lease_until = NULL
             WHERE connector_id = $id::uuid AND refresh_lease_id = ${leaseId.toString}::uuid""").map(_ => ())
  }

  /** Stores the tokens of a successful refresh as new rows, deletes the two they replace and clears the lease, in one transaction, only
   *  where the grant still holds `startedFrom`. `true` also when the grant already points at `tokens` (an earlier attempt of this store).
   *  `false`: it was removed or replaced, and nothing was written. */
  def storeRefreshed(owner: UserId, connectorId: ConnectorId, startedFrom: UUID, tokens: PreparedSignInTokens, times: TokenTimes): Future[Boolean] = {
    val id = connectorId.value
    val action: DBIO[Boolean] = lockGrant(id).flatMap {
      case Some((current, _, _)) if current == tokens.generation.toString => DBIO.successful(true)
      case Some((current, refresh, access)) if current == startedFrom.toString =>
        for {
          _ <- tokens.insert
          _ <- sqlu"""UPDATE connector_oauth_grants SET generation = ${tokens.generation.toString}::uuid,
                        refresh_credential_id = ${tokens.refreshId.map(_.toString)}::uuid,
                        access_credential_id = ${tokens.accessId.toString}::uuid,
                        renew_at = now() + interval '1 second' * ${times.renewInSeconds},
                        expires_at = now() + interval '1 second' * ${times.expiresInSeconds},
                        refused_at = NULL, refresh_lease_id = NULL, refresh_lease_until = NULL, updated_at = now()
                      WHERE connector_id = $id::uuid"""
          _ <- removal.credential(refresh)
          _ <- removal.credential(access)
        } yield true
      case _ => DBIO.successful(false)
    }
    ctx.withUserContext(owner.value)(action)
  }

  /** The provider refused the refresh token: both credentials are deleted and the row is kept as "sign in again", only if it still holds
   *  the refused generation, so a late answer never ends a newer sign-in. */
  def endSignIn(owner: UserId, connectorId: ConnectorId, generation: UUID): Future[Boolean] = {
    val id = connectorId.value
    val action: DBIO[Boolean] = lockGrant(id).flatMap {
      case Some((current, refresh, access)) if current == generation.toString =>
        for {
          _ <- sqlu"""UPDATE connector_oauth_grants SET refresh_credential_id = NULL, access_credential_id = NULL, renew_at = NULL,
                        expires_at = NULL, refresh_lease_id = NULL, refresh_lease_until = NULL, updated_at = now()
                      WHERE connector_id = $id::uuid"""
          _ <- removal.credential(refresh)
          _ <- removal.credential(access)
        } yield true
      case _ => DBIO.successful(false)
    }
    ctx.withUserContext(owner.value)(action)
  }

  /** The API refused this generation's access token: it is expired for everyone, at most once in 10 minutes per grant. The conditions are
   *  in the statement, so of two reads refused together one expires the token and the other sees it done. */
  def expireAfterRefusal(owner: UserId, connectorId: ConnectorId, generation: UUID): Future[Boolean] = {
    val id = connectorId.value
    update(owner)(
      sqlu"""UPDATE connector_oauth_grants SET renew_at = now(), expires_at = now(), refusal_renewed_at = now(), updated_at = now()
             WHERE connector_id = $id::uuid AND generation = ${generation.toString}::uuid AND refresh_credential_id IS NOT NULL
               AND (renew_at IS NULL OR renew_at > now())
               AND (refusal_renewed_at IS NULL OR refusal_renewed_at <= now() - interval '10 minutes')""")
  }

  /** Records, or clears, that the API's last answer about this generation's token was a refusal. */
  def markRefused(owner: UserId, connectorId: ConnectorId, generation: UUID, refused: Boolean): Future[Unit] = {
    val id = connectorId.value
    update(owner)(
      sqlu"""UPDATE connector_oauth_grants SET refused_at = CASE WHEN $refused THEN now() END, updated_at = now()
             WHERE connector_id = $id::uuid AND generation = ${generation.toString}::uuid""").map(_ => ())
  }

  /** Disconnect: the grant, both token rows and any open state of the caller's Connector. */
  def disconnect(owner: UserId, connectorId: ConnectorId): Future[Unit] = {
    val uid = owner.value
    val id  = connectorId.value
    val action: DBIO[Unit] = lockConnector(uid, id).flatMap {
      case Some(_) => removal.all(UUID.fromString(id))
      case None    => DBIO.successful(())
    }
    ctx.withUserContext(uid)(action)
  }

  private def lockConnector(uid: String, id: String): DBIO[Option[(String, String)]] =
    sql"SELECT base_url, config::text FROM connectors WHERE id = $id::uuid AND owner_id = $uid::uuid FOR UPDATE".as[(String, String)].headOption

  private def lockGrant(id: String): DBIO[Option[(String, Option[String], Option[String])]] =
    sql"""SELECT generation::text, refresh_credential_id::text, access_credential_id::text
          FROM connector_oauth_grants WHERE connector_id = $id::uuid FOR UPDATE""".as[(String, Option[String], Option[String])].headOption

  private def update(owner: UserId)(statement: DBIO[Int]): Future[Boolean] = ctx.withUserContext(owner.value)(statement).map(_ == 1)
}

object ConnectorOAuthRepository {

  /** `connector_credentials.name` of the two token rows. */
  val RefreshName: String = "connector-oauth:refresh"
  val AccessName: String  = "connector-oauth:access"

  private val SelectGrants: String =
    """SELECT connector_id::text, bound_to, generation::text, refresh_credential_id::text, access_credential_id::text,
              (renew_at IS NOT NULL AND renew_at <= now()), (expires_at IS NOT NULL AND expires_at <= now()),
              refresh_lease_id::text, (refresh_lease_until IS NOT NULL AND refresh_lease_until > now()),
              (refused_at IS NOT NULL), signed_in_at
       FROM connector_oauth_grants"""

  private implicit val grantResult: GetResult[ConnectorGrant] = GetResult { r =>
    ConnectorGrant(
      r.nextString(), r.nextString(), UUID.fromString(r.nextString()),
      r.nextStringOption().map(UUID.fromString), r.nextStringOption().map(UUID.fromString),
      r.nextBoolean(), r.nextBoolean(),
      r.nextStringOption().map(UUID.fromString), r.nextBoolean(),
      r.nextBoolean(), r.nextTimestamp().toInstant
    )
  }
}
