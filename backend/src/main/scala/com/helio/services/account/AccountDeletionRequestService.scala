package com.helio.services.account

import com.helio.domain.model.AuthenticatedUser
import com.helio.domain.util.Clock
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.account.AccountDeletionRequestRepository
import com.helio.infrastructure.persistence.account.AccountDeletionRequestRepository.{Accepted, Changed, Checked, LastOwner}
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.services.ServiceError
import com.helio.services.auth.{AuthRefusal, AuthRefusalKind, AuthService, FailedSignIn, LoginThrottle, MfaService}

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

/** HEL-562 D6: is it the account's owner who asks? The password where the account has one, else a sign-in at most 10
 *  minutes old; a current or backup code as well where a second factor is on; failures count toward the sign-in lockout.
 *  The caller has already refused a personal access token. */
class AccountDeletionRequestService(
    userRepo: UserRepository,
    authService: AuthService,
    mfaService: Option[MfaService],
    throttle: LoginThrottle,
    repo: AccountDeletionRequestRepository,
    clock: Clock
)(implicit ec: ExecutionContext) {

  import AccountDeletionRequestService._

  /** What the page has to ask for. `sessionToken` is the caller's session cookie. */
  def requirements(user: AuthenticatedUser, sessionToken: String): Future[Either[ServiceError, Requirements]] =
    facts(user, sessionToken).flatMap {
      case None => Future.successful(Left(Failed))
      case Some(f) =>
        repo.isLastOwner(user.id).map(last =>
          Right(Requirements(f.passwordHash.isDefined, f.codeRequired, f.passwordHash.isEmpty, f.recentSignIn, last))
        )
    }

  def request(user: AuthenticatedUser, sessionToken: String, password: Option[String], code: Option[String]): Future[Either[ServiceError, Unit]] =
    facts(user, sessionToken).flatMap {
      case None => Future.successful(Left(Failed))
      case Some(f) =>
        // Before the proof is judged, so a refused last owner does not use up a backup code; checked again under the lock.
        repo.isLastOwner(user.id).flatMap {
          case true                                                  => Future.successful(Left(LastOwnerRefused))
          case false if f.passwordHash.isEmpty && !f.recentSignIn    => Future.successful(Left(RecentSignInRequired))
          case false                                                 => confirmed(user, sessionToken, f, password, code)
        }
    }

  private def facts(user: AuthenticatedUser, sessionToken: String): Future[Option[Facts]] =
    for {
      account <- userRepo.findById(user.id)
      session <- userRepo.findSession(sessionToken)
      hash    <- userRepo.getPasswordHash(user.id)
      mfa     <- mfaService.fold(Future.successful(false))(_.status(user).map(_.exists(_.enabled)))
    } yield for {
      a <- account
      s <- session
    } yield Facts(a.email, hash, mfa, s.createdAt.isAfter(clock.now().minusSeconds(RecentSignInSeconds)))

  private def confirmed(
      user: AuthenticatedUser,
      sessionToken: String,
      facts: Facts,
      password: Option[String],
      code: Option[String]
  ): Future[Either[ServiceError, Unit]] = {
    def submit(attempt: LoginThrottle.Attempt): Future[Either[ServiceError, Unit]] =
      repo.request(Checked(user.id, TokenHashing.sha256Hex(sessionToken), facts.passwordHash, facts.codeRequired)).transformWith {
        case Success(Accepted)  => attempt.established().map(_ => Right(()))
        case Success(LastOwner) => attempt.challenged().map(_ => Left(LastOwnerRefused))
        case Success(Changed)   => attempt.challenged().map(_ => Left(Failed))
        // The proof held and the server failed: give the charge back, so "try again" cannot lock the person out.
        case Failure(error)     => attempt.challenged().flatMap(_ => Future.failed(error))
      }

    if (facts.passwordHash.isEmpty && !facts.codeRequired) submit(LoginThrottle.NoAttempt)
    else
      throttle.admit(facts.email).flatMap {
        case Left(locked) => Future.successful(Left(locked))
        case Right(attempt) =>
          proven(user, facts, password, code).flatMap {
            case true => submit(attempt)
            case false =>
              attempt.failed(FailedSignIn.ConfirmationFailed, Some(user.id))
              Future.successful(Left(ConfirmationFailed))
          }
      }
  }

  /** Password and code are judged together (one answer, one charge); a code is only looked at once the password holds, so a
   *  wrong password does not use up a backup code. */
  private def proven(user: AuthenticatedUser, facts: Facts, password: Option[String], code: Option[String]): Future[Boolean] = {
    val passwordHolds = facts.passwordHash.forall(hash => password.exists(authService.checkPassword(_, hash)))
    if (!passwordHolds) Future.successful(false)
    else if (!facts.codeRequired) Future.successful(true)
    else (mfaService, code) match {
      case (Some(mfa), Some(value)) => mfa.confirmCurrentCode(value, user.id)
      case _                        => Future.successful(false)
    }
  }
}

object AccountDeletionRequestService {

  /** How old a session may be to stand in for a password. */
  val RecentSignInSeconds: Long = 600L

  final case class Requirements(
      passwordRequired: Boolean,
      codeRequired: Boolean,
      recentSignInRequired: Boolean,
      recentSignIn: Boolean,
      lastOwner: Boolean
  )

  private final case class Facts(email: String, passwordHash: Option[String], codeRequired: Boolean, recentSignIn: Boolean)

  /** 403, never 401: the web client signs the user out on any 401. */
  private def refusal(kind: AuthRefusalKind, code: String, message: String): ServiceError =
    ServiceError.AuthRefused(AuthRefusal(kind, code, message))

  val ConfirmationFailed: ServiceError =
    refusal(AuthRefusalKind.Unverified, "CONFIRMATION_FAILED", "That password or code is not right.")
  val RecentSignInRequired: ServiceError =
    refusal(AuthRefusalKind.Unverified, "RECENT_SIGN_IN_REQUIRED", "Sign in again to confirm it is you.")
  val LastOwnerRefused: ServiceError =
    refusal(AuthRefusalKind.Conflict, "LAST_OWNER", "This is the only owner account, so it cannot be deleted.")
  private val Failed: ServiceError = ServiceError.Conflict("Your account was not deleted. Try again.")
}
