package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.crypto.TokenHashing
import com.helio.domain.model.{User, UserId, UserSession, UserTier}
import com.helio.domain.util.EmailNormalizer
import com.helio.infrastructure.persistence.account.LiveAccountGuard
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

class UserRepository(db: JdbcBackend.Database)(implicit ec: ExecutionContext) {

  import UserRepository._

  private val users    = TableQuery[UserTable]
  private val sessions = TableQuery[SessionTable]

  private def rowToDomain(row: UserRow): User =
    User(
      id          = UserId(row.id.toString),
      email       = row.email,
      displayName = row.displayName,
      createdAt   = row.createdAt,
      googleId    = row.googleId,
      avatarUrl   = row.avatarUrl,
      tier        = UserTier.fromString(row.tier).getOrElse(
        throw new IllegalStateException(s"Unknown tier in DB for user ${row.id}: '${row.tier}'")
      ),
      emailVerifiedAt = row.emailVerifiedAt
    )

  /** Reconstructs the domain session with the caller's raw `token`, not the
   *  row's `tokenHash` — the row never carries the raw value (HEL-288). */
  private def sessionRowToDomain(row: SessionRow, rawToken: String): UserSession =
    UserSession(
      token     = rawToken,
      userId    = UserId(row.userId.toString),
      createdAt = row.createdAt,
      expiresAt = row.expiresAt
    )

  def findById(userId: UserId): Future[Option[User]] =
    db.run(users.filter(_.id === UUID.fromString(userId.value)).result.headOption)
      .map(_.map(rowToDomain))

  def findByEmail(email: String): Future[Option[User]] =
    db.run(users.filter(_.email.toLowerCase === EmailNormalizer.normalize(email)).result.headOption)
      .map(_.map(rowToDomain))

  def findByGoogleId(googleId: String): Future[Option[User]] =
    db.run(users.filter(_.googleId === googleId).result.headOption)
      .map(_.map(rowToDomain))

  def insert(user: User, passwordHash: Option[String]): Future[User] = {
    val row = UserRow(
      id           = UUID.fromString(user.id.value),
      email        = user.email,
      passwordHash = passwordHash,
      displayName  = user.displayName,
      createdAt    = user.createdAt,
      googleId     = user.googleId,
      avatarUrl    = user.avatarUrl,
      tier         = UserTier.asString(user.tier),
      emailVerifiedAt = user.emailVerifiedAt
    )
    db.run(users += row).map(_ => user)
  }

  /** A returning Google login (HEL-1856: the `google_id` lookup is `GoogleSignInResolver`'s, so it is not repeated here).
   *  `ownerEligible` (HEL-1852) is computed by `AuthService.completeOAuth` -- true only for a Google-VERIFIED email on the
   *  owner allowlist -- so this repository never decides Owner itself: the user is promoted iff eligible and not already
   *  `owner`, in the same update as the avatar refresh. Never demotes. */
  def updateReturningGoogleUser(existingUser: User, avatarUrl: Option[String], ownerEligible: Boolean, markVerified: Boolean = false): Future[User] = {
    val promoted = ownerEligible && existingUser.tier != UserTier.Owner
    val newTier  = if (promoted) UserTier.Owner else existingUser.tier
    // HEL-1715: an account created by an older revision has no verification time; the caller (GoogleSignInResolver) asks for the
    // repair only when Google's verified email equals the stored one. Never overwrites an existing time.
    // The verification column is written ONLY when repairing, and only where it is still NULL, so a confirm that committed between
    // this read and this write is never overwritten with the stale NULL.
    val repair     = markVerified && existingUser.emailVerifiedAt.isEmpty
    val verifiedAt = if (repair) Some(Instant.now()) else existingUser.emailVerifiedAt
    // HEL-562 D4: a sign-in that found the account before a deletion request gives the blanked row none of its old values back.
    val target     = users.filter(u => u.id === UUID.fromString(existingUser.id.value) && u.deletionRequestedAt.isEmpty)
    val updateAction =
      if (repair) {
        val repaired = target.filter(_.emailVerifiedAt.isEmpty)
        for {
          _ <- target.map(u => (u.avatarUrl, u.tier)).update((avatarUrl, UserTier.asString(newTier)))
          _ <- repaired.map(_.emailVerifiedAt).update(verifiedAt)
        } yield ()
      } else target.map(u => (u.avatarUrl, u.tier)).update((avatarUrl, UserTier.asString(newTier))).map(_ => ())
    db.run(updateAction).map(_ => existingUser.copy(avatarUrl = avatarUrl, tier = newTier, emailVerifiedAt = verifiedAt))
  }

  /** Inserts the first-time Google user: created `owner` iff `ownerEligible`, else `free`. A `lower(email)` collision
   *  surfaces as the database's unique violation (23505); the caller (`GoogleSignInResolver`) recovers it. */
  def insertGoogleUser(
      googleId: String,
      email: String,
      displayName: Option[String],
      avatarUrl: Option[String],
      ownerEligible: Boolean
  ): Future[User] = {
    val now  = Instant.now()
    val tier = if (ownerEligible) UserTier.Owner else UserTier.Free
    val newUser = User(
      id          = UserId(UUID.randomUUID().toString),
      email       = email,
      displayName = displayName,
      createdAt   = now,
      googleId    = Some(googleId),
      avatarUrl   = avatarUrl,
      tier        = tier,
      // HEL-1715: Google reported this email verified (the resolver refuses otherwise), so the account is verified from creation.
      emailVerifiedAt = Some(now)
    )
    val row = UserRow(
      id           = UUID.fromString(newUser.id.value),
      email        = newUser.email,
      passwordHash = None,
      displayName  = newUser.displayName,
      createdAt    = newUser.createdAt,
      googleId     = newUser.googleId,
      avatarUrl    = newUser.avatarUrl,
      tier         = UserTier.asString(newUser.tier),
      emailVerifiedAt = newUser.emailVerifiedAt
    )
    db.run(users += row).map(_ => newUser)
  }

  /** Persists a tier change directly -- a bare column update (the explicit "manual grant" path;
   *  no auth path calls it to write `owner` since HEL-1852). A no-op-shaped success for an unknown id. */
  def updateTier(userId: UserId, tier: UserTier): Future[Unit] =
    db.run(users.filter(_.id === UUID.fromString(userId.value)).map(_.tier).update(UserTier.asString(tier)))
      .map(_ => ())

  def getPasswordHash(userId: UserId): Future[Option[String]] =
    db.run(users.filter(_.id === UUID.fromString(userId.value)).map(_.passwordHash).result.headOption)
      .map(_.flatten)

  /** Hashes the raw token before insert (HEL-288); returns the original
   *  (raw-token) `session` unchanged so callers (`AuthService`) can still
   *  return it in `AuthResponse.token`. */
  def createSession(session: UserSession): Future[UserSession] = {
    val row = SessionRow(
      tokenHash = TokenHashing.sha256Hex(session.token),
      userId    = UUID.fromString(session.userId.value),
      createdAt = session.createdAt,
      expiresAt = session.expiresAt
    )
    // HEL-562 D4: nothing is written for an account that has asked to be deleted (`AccountClosedException`).
    db.run(LiveAccountGuard.whenOpen(session.userId.value)(sessions += row).transactionally).map(_ => session)
  }

  /** HEL-1716 D5: the password sign-in's session insert, conditional. One transaction takes the user row `FOR SHARE` (a password
   *  reset holds it `FOR UPDATE`, so the two cannot interleave) and inserts only while `password_hash` is still the hash the caller
   *  verified; `false` means the password changed meanwhile and the sign-in must fail as a wrong password. */
  def createSessionIfPasswordUnchanged(session: UserSession, verifiedHash: String): Future[Boolean] = {
    val uid = session.userId.value
    val row = SessionRow(
      tokenHash = TokenHashing.sha256Hex(session.token),
      userId    = UUID.fromString(uid),
      createdAt = session.createdAt,
      expiresAt = session.expiresAt
    )
    val action =
      for {
        current <- sql"SELECT password_hash FROM users WHERE id = $uid::uuid FOR SHARE".as[Option[String]].headOption
        ok      <- if (current.flatten.contains(verifiedHash)) (sessions += row).map(_ => true) else DBIO.successful(false)
      } yield ok
    db.run(action.transactionally)
  }

  /** Hashes the incoming raw `token` before querying (HEL-288); the raw value
   *  itself is never compared against the database. */
  def findSession(token: String): Future[Option[UserSession]] =
    db.run(sessions.filter(_.tokenHash === TokenHashing.sha256Hex(token)).result.headOption)
      .map(_.map(sessionRowToDomain(_, token)))

  /** Hashes the incoming raw `token` before deleting (HEL-288). */
  def deleteSession(token: String): Future[Unit] =
    db.run(sessions.filter(_.tokenHash === TokenHashing.sha256Hex(token)).delete).map(_ => ())
}

object UserRepository {

  /** HEL-1716: every session of a user, as an action to compose into a larger transaction (the password reset). */
  def deleteSessionsOf(userId: UserId): DBIO[Int] = {
    val uid = userId.value
    sqlu"DELETE FROM user_sessions WHERE user_id = $uid::uuid"
  }

  implicit val instantColumnType: BaseColumnType[Instant] =
    MappedColumnType.base[Instant, Timestamp](
      instant => Timestamp.from(instant),
      ts      => ts.toInstant
    )

  final case class UserRow(
      id: UUID,
      email: String,
      passwordHash: Option[String],
      displayName: Option[String],
      createdAt: Instant,
      googleId: Option[String] = None,
      avatarUrl: Option[String] = None,
      // HEL-703: kept as the raw wire string here (parsed/rendered via UserTier.fromString/
      // asString at the rowToDomain/insert/insertGoogleUser boundaries) -- mirrors
      // AgentMemoryRepository's own AgentMemoryRow.kind: String convention.
      tier: String = "free",
      // HEL-1715
      emailVerifiedAt: Option[Instant] = None
  )

  final case class SessionRow(
      tokenHash: String,
      userId: UUID,
      createdAt: Instant,
      expiresAt: Instant
  )

  class UserTable(tag: Tag) extends Table[UserRow](tag, "users") {
    def id           = column[UUID]("id", O.PrimaryKey)
    def email        = column[String]("email")
    def passwordHash = column[Option[String]]("password_hash")
    def displayName  = column[Option[String]]("display_name")
    def createdAt    = column[Instant]("created_at")
    def googleId     = column[Option[String]]("google_id")
    def avatarUrl    = column[Option[String]]("avatar_url")
    def tier         = column[String]("tier")
    def emailVerifiedAt = column[Option[Instant]]("email_verified_at")
    def deletionRequestedAt = column[Option[Instant]]("deletion_requested_at")
    def * = (id, email, passwordHash, displayName, createdAt, googleId, avatarUrl, tier, emailVerifiedAt) <> (UserRow.tupled, UserRow.unapply)
  }

  class SessionTable(tag: Tag) extends Table[SessionRow](tag, "user_sessions") {
    def tokenHash = column[String]("token_hash", O.PrimaryKey)
    def userId    = column[UUID]("user_id")
    def createdAt = column[Instant]("created_at")
    def expiresAt = column[Instant]("expires_at")
    def * = (tokenHash, userId, createdAt, expiresAt) <> (SessionRow.tupled, SessionRow.unapply)
  }
}
