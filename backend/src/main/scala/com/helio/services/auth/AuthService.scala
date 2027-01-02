package com.helio.services.auth

import com.helio.domain.features.FeatureFlagResolver
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.telemetry.ProductEventService
import com.github.t3hnar.bcrypt._
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.auth.{AuthResponse, GoogleProfile, LoginRequest, RegisterRequest, UserResponse}
import com.helio.domain.model.{AuditSource, User, UserId, UserSession, UserTier}
import com.helio.infrastructure.persistence.account.AccountClosedException
import com.helio.infrastructure.persistence.auth.{UserPreferenceRepository, UserRepository}
import spray.json.JsObject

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
    emailVerification: Option[EmailVerificationService] = None,
    // HEL-2216: the process's one resolver (`ApiRoutes` forwards it); a fixture that passes none gets the shipped default (Sheets off).
    featureFlags: FeatureFlagResolver = FeatureFlagResolver.default
)(implicit ec: ExecutionContext) {

  import AuthService._

  private val userResponses = new UserResponseAssembler(preferenceRepo, emailVerification.getOrElse(EmailVerificationStates.NotTracked), featureFlags)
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
    def rejected(reason: String, userId: Option[UserId]): Future[Either[ServiceError, LoginOutcome]] = {
      auditFailedLogin(reason, userId)
      attempt.failed(reason, userId)
      Future.successful(Left(ServiceError.Unauthorized()))
    }
    userRepo.findByEmail(req.email).flatMap {
      case None =>
        // Run dummy bcrypt to equalise timing — prevents user enumeration via response time.
        checkPassword(req.password, DummyHash)
        rejected(FailedSignIn.UnknownAddress, None)
      case Some(user) =>
        userRepo.getPasswordHash(user.id).flatMap {
          case None =>
            // HEL-499 D4: an account with no password (Google-only) pays the same bcrypt as an unknown email, so its
            // response time does not reveal that the account exists.
            checkPassword(req.password, DummyHash)
            rejected(FailedSignIn.NoPassword, Some(user.id))
          case Some(hash) if checkPassword(req.password, hash) =>
            // HEL-1852: password login never changes the tier (no allowlist promotion); the MFA
            // gate decides whether a session is minted or a challenge is returned.
            // HEL-1716 D5: the session or challenge is created only while the password is still the one just verified.
            finishPasswordLogin(user, hash).flatMap {
              case None => rejected(FailedSignIn.NotCompleted, Some(user.id))
              case Some(outcome) =>
                auditLoginOutcome(user.id, outcome)
                // HEL-499: only an established session clears the count; a challenge gives its charge back.
                val settled = outcome match {
                  case LoginOutcome.SessionEstablished(_) => attempt.established()
                  case LoginOutcome.MfaRequired(_)        => attempt.challenged()
                }
                settled.map(_ => Right(outcome))
            }
          case Some(_) =>
            rejected(FailedSignIn.WrongPassword, Some(user.id))
        }
    }
  }

  /** HEL-562 D17: a reason and, for an address with an account, its id ([[FailedSignIn]]); neither the typed address nor the
   *  password is ever passed to `record`. `actorUserId = None` (the identity was never established). */
  private def auditFailedLogin(reason: String, userId: Option[UserId]): Unit =
    audit(None, "auth.login.failed", FailedSignIn.metadata(reason, userId))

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
        // is the refusal code alone -- never the address (HEL-562 D17), a token or the Google `sub`.
        audit(None, "auth.login.failed", FailedSignIn.metadata(refusal.code))
        Future.successful(Left(refusal))
      case Right(GoogleSignInResolver.Resolved(user, wasCreated)) =>
        (for {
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
          Right(outcome): Either[AuthRefusal, LoginOutcome]
        }).recover {
          // HEL-562 D4: the account asked to be deleted after this sign-in had found it; no session, no challenge.
          case _: AccountClosedException => Left(AuthRefusal.SignInInterrupted)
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

  /** HEL-1716 D11: a password over 71 CHARACTERS (`String.length`, the library's own measure) cannot be any account's password, so
   *  it is wrong without calling the library, which would throw with the password in its message. One dummy check keeps the cost
   *  of the answer that of any other wrong password. A password within 71 characters is checked as before, whatever its bytes. */
  private[services] def checkPassword(password: String, hash: String): Boolean =
    if (password.length > MaxPasswordChars) { verifyPassword(OverLengthProbe, DummyHash); false }
    else verifyPassword(password, hash)

  /** HEL-1716 D5: [[finishLogin]] for the password path. `None` = the password changed after it was verified (a reset committed in
   *  between), so the attempt fails as a wrong password and nothing is created. */
  private def finishPasswordLogin(user: User, verifiedHash: String): Future[Option[LoginOutcome]] = {
    def mint: Future[Option[LoginOutcome]] = {
      val session = buildSession(user.id, Instant.now())
      userRepo.createSessionIfPasswordUnchanged(session, verifiedHash).flatMap {
        case true  => authResultOf(session, user).map(r => Some(LoginOutcome.SessionEstablished(r)))
        case false => Future.successful(None)
      }
    }
    mfaService match {
      case Some(svc) =>
        svc.createGuardedChallenge(user, verifiedHash).flatMap {
          case MfaService.ChallengeResult.Created(token) => Future.successful(Some(LoginOutcome.MfaRequired(token)))
          case MfaService.ChallengeResult.PasswordChanged => Future.successful(None)
          case MfaService.ChallengeResult.NoMfa           => mint
        }
      case None => mint
    }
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

  /** The library throws above 71 characters. No account can hold a longer password (new ones are limited to 71 BYTES). */
  private val MaxPasswordChars = 71
  private val OverLengthProbe  = "x" * 12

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
