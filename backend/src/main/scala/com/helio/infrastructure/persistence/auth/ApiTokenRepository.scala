package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model.{ApiToken, ApiTokenId, AuthenticatedUser, StoredJson, UserId}
import slick.jdbc.PostgresProfile.api._
import spray.json.DefaultJsonProtocol._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Persistence for Personal Access Tokens (HEL-148 Phase 1).
 *
 *  Pool selection per method matters here:
 *
 *  - `createIfSessionAlive` (the only insert: it refuses once the session is gone, HEL-1716 D6) / `list` / `revoke` are request-bound user actions and run
 *    under [[DbContext.withUserContext]], so the V42 owner-only RLS policy
 *    scopes every read and write to the caller's own tokens.
 *  - `findUserByTokenHash` / `touchLastUsed` are the authentication path
 *    itself: they execute BEFORE any user identity exists, so — exactly like
 *    the `user_sessions` lookup — they must use the privileged pool. */
class ApiTokenRepository(ctx: DbContext)(implicit ec: ExecutionContext) {

  import ApiTokenRepository._

  private val tokens = TableQuery[ApiTokenTable]

  /** HEL-1716 D6: the guarded insert of `POST /api/tokens`, on the app pool under the owner's context (so the owner-only policy still
   *  scopes the insert; `users` and `user_sessions` carry no RLS, and the privileged pool is not needed). Three statements in one
   *  transaction: lock the `users` row `FOR SHARE` (a password reset holds it `FOR UPDATE`, so the two cannot interleave), read the
   *  calling session row `FOR KEY SHARE` (a fresh snapshot after the lock wait, which one combined statement would not take), insert
   *  only if that session still exists. `None` = the session is gone (a reset ended it): nothing was inserted. */
  def createIfSessionAlive(token: ApiToken, sessionTokenHash: String): Future[Option[ApiToken]] = {
    val uid = token.userId.value
    ctx.withUserContext(uid)(
      for {
        _     <- sql"SELECT 1 FROM users WHERE id = $uid::uuid FOR SHARE".as[Int].headOption
        alive <- sql"""SELECT 1 FROM user_sessions WHERE user_id = $uid::uuid AND token_hash = $sessionTokenHash AND expires_at > now()
                       FOR KEY SHARE""".as[Int].headOption
        made  <- if (alive.isDefined) (tokens += toRow(token)).map(_ => Some(token): Option[ApiToken])
                 else DBIO.successful(None: Option[ApiToken])
      } yield made
    )
  }

  /** Resolve a token hash to its owner and the resolving token's id, honoring
   *  expiry (HEL-483: the returned id lets callers attribute
   *  `AuthenticatedUser.tokenId` for audit purposes).
   *
   *  Privileged callsite: this IS the authentication step — it runs before an
   *  `AuthenticatedUser` exists, so no user context can be set. RLS bypass is
   *  correct here for the same reason the `user_sessions` lookup bypasses it:
   *  the row's own `user_id` is the identity being established, and the
   *  resolved user then inherits normal RLS visibility for the request. */
  def findUserByTokenHash(hash: String): Future[Option[(AuthenticatedUser, ApiTokenId)]] = {
    val now = Instant.now()
    ctx.withSystemContext(
      tokens
        .filter(t => t.tokenHash === hash && (t.expiresAt.isEmpty || t.expiresAt > now))
        .map(t => (t.id, t.userId))
        .result
        .headOption
    ).map(_.map { case (id, uid) =>
      (AuthenticatedUser(UserId(uid.toString)), ApiTokenId(id.toString))
    })
  }

  /** Resolve a token hash to its owner, id, AND scope (HEL-369). Same
   *  privileged pre-auth lookup as [[findUserByTokenHash]] (unchanged, left
   *  for every existing caller), additionally selecting `id` and
   *  `scoped_pipeline_ids`. Only `AuthDirectives.confineScopedToken` calls
   *  this. */
  def findPrincipalByTokenHash(hash: String): Future[Option[(AuthenticatedUser, ApiTokenId, Option[Set[String]])]] = {
    val now = Instant.now()
    ctx.withSystemContext(
      tokens
        .filter(t => t.tokenHash === hash && (t.expiresAt.isEmpty || t.expiresAt > now))
        .map(t => (t.id, t.userId, t.scopedPipelineIds))
        .result
        .headOption
    ).map(_.map { case (id, uid, scopedJson) =>
      (AuthenticatedUser(UserId(uid.toString)), ApiTokenId(id.toString), scopedJson.map(decodeScope))
    })
  }

  /** Record token usage. Privileged callsite: invoked from the pre-auth
   *  resolution path (same justification as [[findUserByTokenHash]]). */
  def touchLastUsed(hash: String): Future[Unit] =
    ctx.withSystemContext(
      tokens.filter(_.tokenHash === hash).map(_.lastUsedAt).update(Some(Instant.now()))
    ).map(_ => ())

  /** All tokens owned by the caller, newest first. RLS-scoped. */
  def list(user: AuthenticatedUser): Future[Seq[ApiToken]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      tokens.filter(_.userId === ownerUuid).sortBy(_.createdAt.desc).result
    ).map(_.map(rowToDomain))
  }

  /** Delete the caller's token. Returns false for unknown or cross-user ids —
   *  existence and authorization are indistinguishable at the API (404). */
  def revoke(id: ApiTokenId, user: AuthenticatedUser): Future[Boolean] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      tokens.filter(t => t.id === UUID.fromString(id.value) && t.userId === ownerUuid).delete
    ).map(_ > 0)
  }

  private def toRow(token: ApiToken): ApiTokenRow =
    ApiTokenRow(
      id                = UUID.fromString(token.id.value),
      userId            = UUID.fromString(token.userId.value),
      tokenHash         = token.tokenHash,
      name              = token.name,
      createdAt         = token.createdAt,
      lastUsedAt        = token.lastUsedAt,
      expiresAt         = token.expiresAt,
      scopedPipelineIds = token.scopedPipelineIds.map(encodeScope)
    )

  private def rowToDomain(row: ApiTokenRow): ApiToken =
    ApiToken(
      id                = ApiTokenId(row.id.toString),
      userId            = UserId(row.userId.toString),
      tokenHash         = row.tokenHash,
      name              = row.name,
      createdAt         = row.createdAt,
      lastUsedAt        = row.lastUsedAt,
      expiresAt         = row.expiresAt,
      scopedPipelineIds = row.scopedPipelineIds.map(decodeScope)
    )
}

object ApiTokenRepository {

  /** HEL-1716 D6: every access token of a user, scoped ones included, as an action inside the password reset's privileged
   *  transaction. The V147 cascade removes the refresh families behind them and V74's `ON DELETE SET NULL` clears the run audit
   *  column; neither is touched by name. Answers how many tokens went. */
  def deleteAllOf(userId: UserId): DBIO[Int] = {
    val uid = userId.value
    sqlu"DELETE FROM api_tokens WHERE user_id = $uid::uuid"
  }

  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  /** Maps Scala String <-> PostgreSQL JSONB -- identity at the Scala level;
   *  the type exists to mark the JSONB-backed column explicitly (mirrors
   *  `AlertRuleRepository.jsonbStringType`/`DataSourceRepository.jsonbStringType`).
   *  HEL-369: `scoped_pipeline_ids` is JSONB (not a native Postgres array --
   *  see V74's migration comment) storing a plain JSON array of pipeline id
   *  strings; [[encodeScope]]/[[decodeScope]] do the domain-boundary
   *  conversion. */
  implicit val jsonbStringType: BaseColumnType[String] =
    MappedColumnType.base[String, String](s => s, s => s)

  private[infrastructure] def encodeScope(ids: Set[String]): String = ids.toVector.sorted.toJson.compactPrint
  private[infrastructure] def decodeScope(json: String): Set[String] = StoredJson.parse(json).convertTo[Vector[String]].toSet

  final case class ApiTokenRow(
      id: UUID,
      userId: UUID,
      tokenHash: String,
      name: String,
      createdAt: Instant,
      lastUsedAt: Option[Instant],
      expiresAt: Option[Instant],
      scopedPipelineIds: Option[String] = None
  )

  class ApiTokenTable(tag: Tag) extends Table[ApiTokenRow](tag, "api_tokens") {
    def id                = column[UUID]("id", O.PrimaryKey)
    def userId            = column[UUID]("user_id")
    def tokenHash         = column[String]("token_hash")
    def name              = column[String]("name")
    def createdAt         = column[Instant]("created_at")
    def lastUsedAt        = column[Option[Instant]]("last_used_at")
    def expiresAt         = column[Option[Instant]]("expires_at")
    def scopedPipelineIds = column[Option[String]]("scoped_pipeline_ids")
    def * = (id, userId, tokenHash, name, createdAt, lastUsedAt, expiresAt, scopedPipelineIds) <> (ApiTokenRow.tupled, ApiTokenRow.unapply)
  }
}
