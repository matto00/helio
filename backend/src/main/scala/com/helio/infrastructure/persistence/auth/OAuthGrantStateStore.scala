package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.OAuthStateStore
import slick.jdbc.PostgresProfile.api._

import scala.concurrent.{ExecutionContext, Future}

/** A started consent flow: the `state` that travels in the consent URL and the PKCE verifier kept server-side. */
final case class IssuedGrantState(state: String, codeVerifier: String) {
  def codeChallenge: String = OAuthStateStore.s256Challenge(codeVerifier)

  override def toString: String = "IssuedGrantState(<redacted>)"
}

/** Single-use, user-bound OAuth state for a provider grant, over one owner table (HEL-492 D3; shared with Twitch by HEL-2257).
 *
 *  Unlike the login store (`OAuthStateRepository`: unauthenticated, privileged pool), the user is known when the flow
 *  starts, so every call runs under [[DbContext.withUserContext]] and the owner RLS policy scopes it to that user. The
 *  consume predicate repeats the user in SQL as well, so the binding does not rest on RLS alone. Expiry is judged by the
 *  database clock (`now()`), as in the login store.
 *
 *  `table` is a constant of the subclass (it is spliced into the SQL), never input. */
class OAuthGrantStateStore(ctx: DbContext, table: String)(implicit ec: ExecutionContext) {

  import OAuthStateValues.jdbc

  /** Issues a state and a verifier for `userId`, valid for [[OAuthStateStore.TtlSeconds]], and prunes that user's expired rows in the
   *  same transaction (RLS keeps the prune from touching anyone else's). */
  def issue(userId: UserId): Future[IssuedGrantState] = {
    val issued = OAuthStateValues.issue()
    val uid    = userId.value
    val insert = jdbc(
      s"INSERT INTO $table (state, user_id, code_verifier, expires_at) VALUES (?, ?::uuid, ?, now() + interval '1 second' * ?)"
    ) { statement =>
      statement.setString(1, issued.state)
      statement.setString(2, uid)
      statement.setString(3, issued.codeVerifier)
      statement.setLong(4, OAuthStateStore.TtlSeconds.toLong)
      statement.executeUpdate()
    }
    val action = sqlu"DELETE FROM #$table WHERE user_id = $uid::uuid AND expires_at <= now()" andThen insert
    ctx.withUserContext(uid)(action).map(_ => issued)
  }

  /** Atomically spends `state` for `userId` and returns its PKCE verifier: one `DELETE ... RETURNING`, so concurrent
   *  callbacks contend on the row and at most one wins. A state issued to another user, an unknown, an expired or an
   *  already-spent one matches nothing (and a foreign row is left untouched). */
  def consume(userId: UserId, state: String): Future[Option[String]] = {
    val uid = userId.value
    ctx.withUserContext(uid)(
      jdbc(s"DELETE FROM $table WHERE state = ? AND user_id = ?::uuid AND expires_at > now() RETURNING code_verifier") { statement =>
        statement.setString(1, state)
        statement.setString(2, uid)
        val result = statement.executeQuery()
        if (result.next()) Some(result.getString(1)) else None
      }
    )
  }
}
