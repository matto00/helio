package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.OAuthStateStore
import slick.jdbc.PostgresProfile.api._

import java.security.SecureRandom
import java.sql.PreparedStatement
import java.util.Base64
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

  /** The two statements that carry a PKCE verifier run as plain JDBC on the transaction's connection: Slick's DEBUG loggers print every bound
   *  value and result row, and a verifier must appear in no log line at any level. */
  private def jdbc[A](sql: String)(run: PreparedStatement => A): DBIO[A] =
    SimpleDBIO { context =>
      val statement = context.connection.prepareStatement(sql)
      try run(statement) finally statement.close()
    }
}
