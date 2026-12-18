package com.helio.infrastructure.persistence.googlesheets

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.OAuthStateStore
import slick.jdbc.PostgresProfile.api._

import java.security.SecureRandom
import java.util.Base64
import scala.concurrent.{ExecutionContext, Future}

/** A started Sheets consent flow: the `state` that travels in the consent URL and the PKCE verifier kept server-side. */
final case class IssuedGrantState(state: String, codeVerifier: String) {
  def codeChallenge: String = OAuthStateStore.s256Challenge(codeVerifier)

  override def toString: String = "IssuedGrantState(<redacted>)"
}

/** HEL-492 D3: single-use, user-bound OAuth state for the Sheets grant (`google_sheets_grant_states`, V165).
 *
 *  Unlike the login store (`OAuthStateRepository`: unauthenticated, privileged pool), the user is known when the flow
 *  starts, so every call runs under [[DbContext.withUserContext]] and the owner RLS policy scopes it to that user. The
 *  consume predicate repeats the user in SQL as well, so the binding does not rest on RLS alone. Expiry is judged by the
 *  database clock (`now()`), as in the login store. */
class GoogleSheetsGrantStateRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  private val rng = new SecureRandom()

  /** Issues a state (128-bit hex) and a verifier (256-bit base64url) for `userId`, valid for [[OAuthStateStore.TtlSeconds]],
   *  and prunes that user's expired rows in the same transaction (RLS keeps the prune from touching anyone else's). */
  def issue(userId: UserId): Future[IssuedGrantState] = {
    val stateBytes = new Array[Byte](16)
    rng.nextBytes(stateBytes)
    val verifierBytes = new Array[Byte](32)
    rng.nextBytes(verifierBytes)
    val issued = IssuedGrantState(
      stateBytes.map("%02x".format(_)).mkString,
      Base64.getUrlEncoder.withoutPadding.encodeToString(verifierBytes)
    )
    val uid        = userId.value
    val ttlSeconds = OAuthStateStore.TtlSeconds
    val action =
      sqlu"DELETE FROM google_sheets_grant_states WHERE user_id = $uid::uuid AND expires_at <= now()" andThen
        sqlu"""INSERT INTO google_sheets_grant_states (state, user_id, code_verifier, expires_at)
               VALUES (${issued.state}, $uid::uuid, ${issued.codeVerifier}, now() + interval '1 second' * $ttlSeconds)"""
    ctx.withUserContext(uid)(action).map(_ => issued)
  }

  /** Atomically spends `state` for `userId` and returns its PKCE verifier: one `DELETE ... RETURNING`, so concurrent
   *  callbacks contend on the row and at most one wins. A state issued to another user, an unknown, an expired or an
   *  already-spent one matches nothing (and a foreign row is left untouched). */
  def consume(userId: UserId, state: String): Future[Option[String]] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      sql"""DELETE FROM google_sheets_grant_states
            WHERE state = $state AND user_id = $uid::uuid AND expires_at > now()
            RETURNING code_verifier""".as[String]
    ).map(_.headOption)
  }
}
