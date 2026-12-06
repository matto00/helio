package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.{IssuedOAuthState, OAuthStateStore}
import slick.jdbc.PostgresProfile.api._

import java.security.SecureRandom
import java.util.Base64
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1019: Postgres-backed OAuth CSRF state store (`oauth_states`, V105) — replaces the
 *  JVM-wide `ConcurrentHashMap` that lived in `object AuthService`, which lost state whenever the
 *  consent redirect and the callback landed on different Cloud Run processes.
 *
 *  Every access goes through `ctx.withSystemContext` (the `helio_privileged`, BYPASSRLS pool):
 *  this store is written by unauthenticated requests, before any user identity exists, so there
 *  is no `app.current_user_id` to scope a policy to. `oauth_states`' deny-all RLS policy
 *  (V105) makes `withSystemContext` the only path capable of reading or writing this table.
 *
 *  Both the write (`issue`) and read (`validateAndConsume`/pruning) predicates use the SQL `now()`
 *  function rather than a JVM `Instant.now()` bound as a parameter, so expiry is evaluated by the
 *  database's own clock — one fewer cross-instance clock-skew surface (design.md, "preserve the
 *  300-second TTL"). Plain SQL interpolation (not the Slick table DSL) is used specifically so
 *  `now()` is evaluated server-side rather than materialized as a JVM timestamp beforehand. */
class OAuthStateRepository(ctx: DbContext)(implicit ec: ExecutionContext) extends OAuthStateStore {

  private val rng = new SecureRandom()

  /** Generates a 16-byte hex (32-char) CSRF state token, inserts it with an `expires_at` computed
   *  by Postgres as `now() + <ttl>`, and prunes expired rows on the same write. Byte-identical
   *  token shape to the pre-HEL-1019 in-memory generator. No caller-facing failure mode changes:
   *  an insert failure fails the enclosing `Future`, which `OAuthRoutes` already surfaces as a
   *  500. */
  override def issue(): Future[IssuedOAuthState] = {
    val bytes = new Array[Byte](16)
    rng.nextBytes(bytes)
    val state = bytes.map("%02x".format(_)).mkString
    // HEL-1857: 256 bits each (a 43-character unpadded base64url string); only the nonce's hash is stored.
    val issued      = IssuedOAuthState(state, randomToken(), randomToken())
    val bindingHash = TokenHashing.sha256Hex(issued.bindingNonce)
    val verifier    = issued.codeVerifier
    val ttlSeconds  = OAuthStateStore.TtlSeconds

    val insertAction = sqlu"""
      INSERT INTO oauth_states (state, expires_at, binding_hash, code_verifier)
      VALUES ($state, now() + interval '1 second' * $ttlSeconds, $bindingHash, $verifier)
    """

    // No request-bound user exists for an unauthenticated OAuth-initiation request — this path
    // MUST run on the privileged pool; `oauth_states`' deny-all policy is the only thing
    // enforcing that (DbContext.scala).
    ctx.withSystemContext(insertAction andThen pruneAction).map(_ => issued)
  }

  /** Atomic single-statement `DELETE FROM oauth_states WHERE state = ? AND binding_hash = ? AND expires_at > now()
   *  RETURNING code_verifier` — not a read followed by a delete, so concurrent validations of the same state contend
   *  on the same row and at most one deletes it (single-use, HEL-1019 design.md). HEL-1857: the binding is part of the
   *  predicate, so a callback that does not hold the starting browser's nonce deletes nothing (the legitimate browser's
   *  state stays usable). A row issued before V153 has a NULL `binding_hash`, which no hash ever equals, so it is never
   *  consumable; a NULL verifier maps to `None` (the state is consumed, and the caller rejects it like an unknown one).
   *  `RETURNING` needs only the SELECT privilege V105 already grants `helio_privileged`. */
  override def validateAndConsume(state: String, bindingNonce: String): Future[Option[String]] = {
    val bindingHash = TokenHashing.sha256Hex(bindingNonce)
    val action = sql"""
      DELETE FROM oauth_states
      WHERE state = $state AND binding_hash = $bindingHash AND expires_at > now()
      RETURNING code_verifier
    """.as[Option[String]]
    // No request-bound user exists for an unauthenticated OAuth-callback request — same
    // privileged-pool justification as `issue` above.
    ctx.withSystemContext(action).map(_.headOption.flatten)
  }

  private def randomToken(): String = {
    val bytes = new Array[Byte](32)
    rng.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  /** Deletes every row whose TTL has elapsed, evaluated by the database clock (`expires_at <=
   *  now()`). Run opportunistically on every `issue` (design.md: "pruning is expiry-driven, not a
   *  scheduled job") — the table's steady-state size is bounded by the login rate over one TTL
   *  window, so no separate cadence knob is needed. Never removes an unexpired row: this
   *  predicate is the complement of the one `validateAndConsume` requires for a row to still be
   *  valid. */
  private def pruneAction =
    sqlu"DELETE FROM oauth_states WHERE expires_at <= now()"
}
