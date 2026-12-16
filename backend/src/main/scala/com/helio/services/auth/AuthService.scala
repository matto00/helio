package com.helio.services.auth

import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.telemetry.ProductEventService
import com.github.t3hnar.bcrypt._
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.auth.{AuthResponse, GoogleProfile, LoginRequest, RegisterRequest, UserResponse}
import com.helio.domain.model.{AuditSource, User, UserId, UserSession, UserTier}
import com.helio.domain.util.EmailNormalizer
import com.helio.infrastructure.persistence.auth.{UserPreferenceRepository, UserRepository}
import spray.json.{JsObject, JsString}

import java.security.SecureRandom
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** Security-critical service.
 *
 *  Moves credential validation, password hashing, session minting and the
 *  OAuth profile→user→session sequence out of `AuthRoutes` / `OAuthRoutes`.
 *  HTTP-level concerns (header parsing, redirect URLs, Google token exchange)
 *  stay in the routes — `OAuthRoutes` continues to own
 *  `exchangeCodeForTokenImpl` and `fetchGoogleProfileImpl` because the test
 *  suite overrides them as protected hooks.
 *
 *  Byte-identical behaviour with the pre-CS2b code is mandatory:
 *  - BCrypt `bcryptBounded(12)` for hashing
 *  - 60-char dummy BCrypt hash for constant-time login compare
 *  - 30-day session expiry (`30L * 24 * 60 * 60` seconds)
 *  - 32-byte hex session tokens
 *  - 16-byte hex CSRF state tokens with 5-minute TTL, persisted via the injected
 *    [[OAuthStateStore]] (HEL-1019: Postgres-backed, cross-process — not an in-memory store) */
/** Internal carrier from `AuthService` to the route layer: the wire-facing
 *  [[AuthResponse]] no longer includes the raw token (HEL-287 CodeQL #8 —
 *  the token is delivered via `Set-Cookie`, not the JSON body), but the
 *  route layer still needs the raw value once, to build that cookie. Never
 *  marshaled to JSON. */
final case class AuthResult(token: String, response: AuthResponse)

/** HEL-702: shared `AuthResult` constructor for [[MfaService.verifyLogin]],
 *  which mints a session independently of [[AuthService]] — `MfaService` is
 *  a collaborator OF `AuthService` (see the `mfaService` ctor param below),
 *  never the reverse, so it cannot call `AuthService`'s private
 *  `authResultOf`. Byte-identical to that private method. */
object AuthResult {
  def of(session: UserSession, user: UserResponse): AuthResult =
    AuthResult(
      token = session.token,
      response = AuthResponse(
        expiresAt = session.expiresAt.toString,
        user      = user
      )
    )
}

/** HEL-702: the outcome of a completed primary-auth attempt (password login
 *  or OAuth callback) once [[AuthService.finishLogin]] has applied the
 *  MFA gate — either a session was minted as today, or a pending challenge
 *  was created and the caller must complete `POST /api/auth/mfa/verify`
 *  before one exists (`mfa-login-gate` spec). */
sealed trait LoginOutcome

object LoginOutcome {
  final case class SessionEstablished(result: AuthResult) extends LoginOutcome
  final case class MfaRequired(challengeToken: String) extends LoginOutcome
}

final class AuthService(
    userRepo: UserRepository,
    tierConfig: UserTierConfig,
    // HEL-702: defaulted so every existing positional `new AuthService(userRepo, tierConfig)`
    // call site (specs, ApiRoutes fixtures) compiles untouched and keeps minting
    // sessions unconditionally — `None` means "MFA feature absent", identical to
    // today's behaviour. See `finishLogin` at the bottom of this class.
    mfaService: Option[MfaService] = None,
    // HEL-477: nullable-optional wiring mirrors mfaService's Option pattern
    // for other collaborators in this file; unlike mfaService this is a raw
    // nullable (matching every other service in this ticket) since `null`
    // is a "not configured" signal, not a domain-meaningful absence.
    auditService: AuditService = null,
    // HEL-1019: injected collaborator, REQUIRED — the pre-HEL-1019 `object AuthService`
    // companion held CSRF state in a JVM-wide `ConcurrentHashMap`, which made two
    // `new AuthService(...)` instances share one store and lost state across the two
    // Cloud Run processes production actually runs. Callers must pass a real
    // `com.helio.infrastructure.persistence.auth.OAuthStateRepository` (Postgres-backed,
    // cross-process) so two independently constructed `AuthService`s never share state.
    stateStore: OAuthStateStore,
    // HEL-1208: best-effort signup telemetry; `None` (default) keeps every existing positional
    // call site compiling and simply records no event.
    productEventService: Option[ProductEventService] = None,
    // HEL-1574: when present, every session-returning response carries the user's preferences.
    preferenceRepo: Option[UserPreferenceRepository] = None,
    // HEL-499: email-keyed failed-login lockout; `None` keeps every fixture that does not wire one unthrottled.
    loginThrottle: Option[LoginThrottle] = None,
    // HEL-1989: the one place a login password is checked against a hash, so a test can count the bcrypt calls.
    verifyPassword: (String, String) => Boolean = AuthService.bcryptVerify,
    // HEL-1715: issues the sign-up verification link, sends the welcome email for a new Google account, and supplies the wire
    // `emailVerification`; `None` (fixtures) keeps today's behaviour: no mail, field omitted.
    emailVerification: Option[EmailVerificationService] = None
)(implicit ec: ExecutionContext) {

  import AuthService._

  private val userResponses = new UserResponseAssembler(preferenceRepo, emailVerification.getOrElse(EmailVerificationStates.NotTracked))
  private val googleResolver = new GoogleSignInResolver(userRepo, tierConfig)

  /** HEL-477: `actorUserId = None` for a failed login (no established
   *  identity to attribute the row to — design.md Decision 4); every other
   *  auth event carries the acting user's id. */
  private def audit(actorUserId: Option[UserId], action: String, metadata: JsObject = JsObject.empty): Unit =
    if (auditService != null)
      auditService.record(actorUserId, None, AuditSource.Ui, action, "user", actorUserId.map(_.value), metadata)


  def register(rawRequest: RegisterRequest): Future[Either[ServiceError, AuthResult]] =
    RequestValidation.validateRegisterRequest(rawRequest) match {
      case Left(err)  => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(req) =>
        userRepo.findByEmail(req.email).flatMap {
          case Some(existing) =>
            Future.successful(Left(registerConflict(existing)))
          case None =>
            val passwordHash = req.password.bcryptBounded(BCryptWorkFactor)
            val now          = Instant.now()
            // HEL-1852: a password signup NEVER grants Owner, even for an allowlisted address -- the
            // address is unverified. Owner comes only from a Google-verified sign-in (`completeOAuth`)
            // or a manual grant.
            val tier = UserTier.Free
            val user = User(
              id          = UserId(UUID.randomUUID().toString),
              email       = req.email,
              displayName = req.displayName,
              createdAt   = now,
              tier        = tier
            )
            val session = buildSession(user.id, now)
            val registered = for {
              createdUser    <- userRepo.insert(user, Some(passwordHash))
              createdSession <- userRepo.createSession(session)
              // HEL-1715: the link is issued (awaited) before the response is built so its state is right; the send itself is not awaited.
              _              <- emailVerification.fold(Future.successful(()))(_.startOnRegister(createdUser))
              result         <- authResultOf(createdSession, createdUser)
              // HEL-1208: after the users row has committed (product_events.user_id is an FK to
              // it); recordSignup swallows its own failures so it can never fail registration.
              _              <- productEventService.fold(Future.successful(()))(_.recordSignup(createdUser.id))
            } yield {
              audit(Some(createdUser.id), "auth.register")
              Right(result): Either[ServiceError, AuthResult]
            }
            // HEL-1852: a concurrent register past the existence check hits the lower(email) unique
            // index (SQLState 23505); that is a 409, not a 500.
            // HEL-1856: re-read the row that won the race so a register that loses to a Google insert still gets the Google hint.
            registered.recoverWith {
              case NonFatal(e) if isUniqueViolation(e) =>
                userRepo.findByEmail(req.email).map(holder => Left(holder.fold[ServiceError](ServiceError.Conflict(PlainConflictMessage))(registerConflict)))
            }
        }
    }

  /** HEL-1856: an email held by a Google account gets the Google hint; any other holder keeps the plain conflict body. */
  private def registerConflict(holder: User): ServiceError =
    if (holder.googleId.isDefined) ServiceError.AuthRefused(AuthRefusal.EmailRegisteredWithGoogle)
    else ServiceError.Conflict(PlainConflictMessage)


  def login(rawRequest: LoginRequest): Future[Either[ServiceError, LoginOutcome]] =
    RequestValidation.validateLoginRequest(rawRequest) match {
      case Left(err)  => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(req) =>
        // HEL-499: a locked email is refused before any lookup or bcrypt, identically for known and unknown accounts.
        loginThrottle.fold[Future[Either[ServiceError, LoginThrottle.Attempt]]](Future.successful(Right(LoginThrottle.NoAttempt)))(_.admit(req.email)).flatMap {
          case Left(refused)  => Future.successful(Left(refused))
          case Right(attempt) => attemptLogin(req, attempt)
        }
    }

  private def attemptLogin(req: LoginRequest, attempt: LoginThrottle.Attempt): Future[Either[ServiceError, LoginOutcome]] = {
    def rejected: Future[Either[ServiceError, LoginOutcome]] = {
      auditFailedLogin(req.email)
      attempt.failed()
      Future.successful(Left(ServiceError.Unauthorized()))
    }
    userRepo.findByEmail(req.email).flatMap {
      case None =>
        // Run dummy bcrypt to equalise timing — prevents user enumeration via response time.
        verifyPassword(req.password, DummyHash)
        rejected
      case Some(user) =>
        userRepo.getPasswordHash(user.id).flatMap {
          case None =>
            // HEL-499 D4: an account with no password (Google-only) pays the same bcrypt as an unknown email, so its
            // response time does not reveal that the account exists.
            verifyPassword(req.password, DummyHash)
            rejected
          case Some(hash) if verifyPassword(req.password, hash) =>
            // HEL-1852: password login never changes the tier (no allowlist promotion); the MFA
            // gate decides whether a session is minted or a challenge is returned.
            finishLogin(user).flatMap { outcome =>
              auditLoginOutcome(user.id, outcome)
              // HEL-499: only an established session clears the count; a challenge gives its charge back.
              val settled = outcome match {
                case LoginOutcome.SessionEstablished(_) => attempt.established()
                case LoginOutcome.MfaRequired(_)        => attempt.challenged()
              }
              settled.map(_ => Right(outcome))
            }
          case Some(_) =>
            rejected
        }
    }
  }

  /** HEL-477 design.md Decision 4: `metadata = {identifier}` only — the raw
   *  password is never passed to `record` in the first place, not
   *  redacted-after-the-fact. `actorUserId = None` (the identity was never
   *  established). */
  private def auditFailedLogin(identifier: String): Unit =
    audit(None, "auth.login.failed", JsObject("identifier" -> JsString(identifier)))

  /** HEL-477 design.md Decision 6: `SessionEstablished` -> `auth.login`;
   *  `MfaRequired` -> `auth.login.challenged` (a session has NOT yet been
   *  established for an MFA-enrolled user — that happens later, in
   *  `MfaService.verifyLogin`). */
  private def auditLoginOutcome(userId: UserId, outcome: LoginOutcome): Unit = outcome match {
    case LoginOutcome.SessionEstablished(_) => audit(Some(userId), "auth.login")
    case LoginOutcome.MfaRequired(_)        => audit(Some(userId), "auth.login.challenged")
  }


  def logout(token: String): Future[Either[ServiceError, Unit]] =
    userRepo.findSession(token).flatMap {
      case None    => Future.successful(Left(ServiceError.Unauthorized("Invalid or expired token")))
      case Some(session) =>
        userRepo.deleteSession(token).map { _ =>
          audit(Some(session.userId), "auth.logout")
          Right(())
        }
    }


  /** Given a Google profile fetched by the route layer, resolve the account (HEL-1856: [[GoogleSignInResolver]] -- verified
   *  email required, never links, a collision with another account is a `Left` refusal) and apply the same MFA gate the
   *  password path uses (`finishLogin`) — either a session is minted, or a pending challenge is returned (HEL-702).
   *  HEL-1852: Owner eligibility is verified-email allowlist only. HEL-477 design.md Decision 6: the same
   *  `auth.login`/`auth.login.challenged` split as the password path above; a refusal audits `auth.login.failed` (HEL-1856).
   *  A failed Google exchange still surfaces as a route-level error before this method is ever called. */
  def completeOAuth(profile: GoogleProfile): Future[Either[AuthRefusal, LoginOutcome]] =
    googleResolver.resolve(profile).flatMap {
      case Left(refusal) =>
        // HEL-1856: a refused Google sign-in is the one OAuth outcome that audits `auth.login.failed`: no actor, and metadata
        // is the normalized email (or "") plus the refusal code -- never a token or the Google `sub`.
        val identifier = profile.email.map(EmailNormalizer.normalize).getOrElse("")
        audit(None, "auth.login.failed", JsObject("identifier" -> JsString(identifier), "reason" -> JsString(refusal.code)))
        Future.successful(Left(refusal))
      case Right(GoogleSignInResolver.Resolved(user, wasCreated)) =>
        for {
          outcome <- finishLogin(user)
          // HEL-1208: a Google-created user is a signup too; without this event they would be
          // permanently absent from signups/day and TTFD. Best-effort like `register`.
          _       <- if (wasCreated) productEventService.fold(Future.successful(()))(_.recordSignup(user.id)) else Future.successful(())
        } yield {
          if (wasCreated) {
            audit(Some(user.id), "auth.register")
            // HEL-1715: a new Google account is verified from creation: one welcome email, no verification email.
            emailVerification.foreach(_.sendWelcome(user.email))
          }
          auditLoginOutcome(user.id, outcome)
          Right(outcome)
        }
    }

  /** HEL-1019: delegates to the injected [[OAuthStateStore]] (Postgres-backed in production) so
   *  the state survives across processes. `Future`-returning because the store is now a database
   *  call — see design.md Decision "the state API becomes asynchronous". */
  def generateCsrfState(): Future[IssuedOAuthState] =
    stateStore.issue()

  /** HEL-1019: delegates to the injected [[OAuthStateStore]]. HEL-1857: consumes the state only for the browser that
   *  holds `bindingNonce`, and yields the PKCE verifier stored with it (`None` = refused). */
  def validateCsrfState(state: String, bindingNonce: String): Future[Option[String]] =
    stateStore.validateAndConsume(state, bindingNonce)


  private def authResultOf(session: UserSession, user: User): Future[AuthResult] =
    userResponses(user).map(AuthResult.of(session, _))

  //
  // Single call site inserted at both session-establishment points above
  // (the password `login` success branch, and `completeOAuth`) rather than
  // restructuring either method — keeps this file's diff isolated to the two
  // one-line call-site swaps above plus this appended block.

  /** `mfaService` absent (the default) mints a session unconditionally,
   *  identical to pre-HEL-702 behaviour. When present, delegates to
   *  [[MfaService.createLoginChallenge]]: `Some(token)` means the account
   *  has MFA enabled, so a challenge is returned instead of a session;
   *  `None` means MFA is not enabled for this account and login proceeds
   *  exactly as if the feature were absent. */
  private def finishLogin(user: User): Future[LoginOutcome] =
    mfaService match {
      case Some(svc) =>
        svc.createLoginChallenge(user).flatMap {
          case Some(challengeToken) => Future.successful(LoginOutcome.MfaRequired(challengeToken))
          case None                 => mintSession(user)
        }
      case None => mintSession(user)
    }

  private def mintSession(user: User): Future[LoginOutcome] = {
    val session = buildSession(user.id, Instant.now())
    userRepo.createSession(session).flatMap(created => authResultOf(created, user).map(LoginOutcome.SessionEstablished(_)))
  }
}

object AuthService {

  /** Postgres unique_violation (SQLState 23505), searched through the cause chain. */
  private[auth] def isUniqueViolation(e: Throwable): Boolean =
    Iterator.iterate[Throwable](e)(_.getCause).takeWhile(_ != null).exists {
      case sql: SQLException => sql.getSQLState == "23505"
      case _                 => false
    }

  private val PlainConflictMessage = "email already registered"

  /** BCrypt work factor — pinned to 12 for byte-identical hashing with the
   *  pre-CS2b code. Do NOT change without a deliberate security review. */
  val BCryptWorkFactor: Int = 12

  /** Session TTL in seconds (30 days). */
  val SessionTtlSeconds: Long = 30L * 24 * 60 * 60

  /** A structurally valid 60-char BCrypt hash used to equalise timing when the
   *  email is not found during login. Format: `$2a$12$<22-char salt><31-char checksum>`.
   *  Must remain the same string the pre-CS2b `AuthRoutes` used. */
  private[services] val DummyHash =
    "$2a$12$WnXAlhcaBqZYNJqSnJmFNeY38EqpqKpUwHiMw.xsJp7yDt0hXJqP2"

  /** Production password check: the bounded bcrypt verification. */
  val bcryptVerify: (String, String) => Boolean = (password, hash) => password.isBcryptedBounded(hash)

  private val rng = new SecureRandom()

  /** 32-byte hex (64-char) session token. */
  def generateSessionToken(): String = {
    val bytes = new Array[Byte](32)
    rng.nextBytes(bytes)
    bytes.map("%02x".format(_)).mkString
  }

  def buildSession(userId: UserId, now: Instant): UserSession =
    UserSession(
      token     = generateSessionToken(),
      userId    = userId,
      createdAt = now,
      expiresAt = now.plusSeconds(SessionTtlSeconds)
    )
}
