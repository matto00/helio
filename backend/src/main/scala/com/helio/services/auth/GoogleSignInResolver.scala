package com.helio.services.auth

import com.helio.api.protocols.auth.GoogleProfile
import com.helio.domain.model.User
import com.helio.domain.util.EmailNormalizer
import com.helio.infrastructure.persistence.auth.UserRepository

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-1856: decides which account a Google profile signs in as -- or refuses it. Never links and never writes to an account
 *  it did not create:
 *  - the profile must carry a verified, non-empty email, checked before any repository call (also for a returning user);
 *  - `google_id` first: a hit is a returning sign-in;
 *  - else the normalized email: a row holding a different `google_id` is `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`, any other row
 *    (a password account) is `EMAIL_REGISTERED_WITH_PASSWORD`;
 *  - else the new user is inserted; a unique violation on that insert (a concurrent sign-in or register) re-runs the lookups
 *    once. If they now find a row it is resolved as above; if they find nothing (the conflicting row vanished) the insert
 *    is attempted one more time with no further recovery. A violation on that last insert propagates (the route's generic
 *    500), the only unresolvable case. */
private[auth] final class GoogleSignInResolver(userRepo: UserRepository, tierConfig: UserTierConfig)(implicit ec: ExecutionContext) {

  import GoogleSignInResolver._

  def resolve(profile: GoogleProfile): Future[Either[AuthRefusal, Resolved]] =
    verifiedEmail(profile) match {
      case None => Future.successful(Left(AuthRefusal.GoogleEmailUnverified))
      case Some(email) =>
        val ownerEligible = tierConfig.isOwnerEmail(email)
        def insert: Future[Either[AuthRefusal, Resolved]] =
          userRepo.insertGoogleUser(profile.sub, email, profile.name, profile.picture, ownerEligible).map(u => Right(Resolved(u, wasCreated = true)))
        def flow(onNotFound: => Future[Either[AuthRefusal, Resolved]]): Future[Either[AuthRefusal, Resolved]] =
          lookup(profile.sub, email).flatMap {
            case Found(user) =>
              userRepo.updateReturningGoogleUser(user, profile.picture, ownerEligible, markVerified = EmailNormalizer.normalize(user.email) == email).map(u => Right(Resolved(u, wasCreated = false)))
            case Refused(refusal) => Future.successful(Left(refusal))
            case NotFound         => onNotFound
          }
        flow(insert.recoverWith { case NonFatal(e) if AuthService.isUniqueViolation(e) => flow(insert) })
    }

  private def lookup(sub: String, email: String): Future[Lookup] =
    userRepo.findByGoogleId(sub).flatMap {
      case Some(user) => Future.successful(Found(user))
      case None =>
        userRepo.findByEmail(email).map {
          case Some(holder) if holder.googleId.isDefined => Refused(AuthRefusal.EmailRegisteredWithOtherGoogle)
          case Some(_)                                   => Refused(AuthRefusal.EmailRegisteredWithPassword)
          case None                                      => NotFound
        }
    }
}

private[auth] object GoogleSignInResolver {

  /** The signed-in account and whether this sign-in created it. */
  final case class Resolved(user: User, wasCreated: Boolean)

  private sealed trait Lookup
  private final case class Found(user: User)          extends Lookup
  private final case class Refused(refusal: AuthRefusal) extends Lookup
  private case object NotFound                        extends Lookup

  /** The normalized email when Google reports it verified and non-empty, else `None` (refuse). */
  def verifiedEmail(profile: GoogleProfile): Option[String] =
    if (!profile.emailVerified) None
    else profile.email.map(EmailNormalizer.normalize).filter(_.nonEmpty)
}
