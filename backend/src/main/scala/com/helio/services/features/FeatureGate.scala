package com.helio.services.features

import com.helio.domain.features.{FeatureFlag, FeatureFlagResolver}
import com.helio.domain.model.{UserId, UserTier}
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.services.ServiceError
import com.helio.services.auth.AuthRefusal

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-2216 C2: the ONE helper that turns a flag and a user id into an answer. Every route and service that needs "is this flag on for
 *  this user" (the grant routes, the brand list, connector and source writes, the token source's owner check) goes through it, so no
 *  route loads the user ad hoc. `tierOf` is a lookup by user id (`AuthenticatedUser` carries no tier). The gate fails CLOSED: a lookup
 *  that fails or finds no user is "off". */
final class FeatureGate(val resolver: FeatureFlagResolver, tierOf: UserId => Future[Option[UserTier]]) {

  private implicit val ec: ExecutionContext = ExecutionContext.parasitic

  /** `Some(answer)`, or `None` when the tier could not be read (a failed lookup or no such user). */
  def decide(flag: FeatureFlag, user: UserId): Future[Option[Boolean]] =
    tierOf(user)
      .map(_.map(resolver.isOn(flag, _)))
      .recover { case NonFatal(_) => None }

  def isOn(flag: FeatureFlag, user: UserId): Future[Boolean] = decide(flag, user).map(_.contains(true))

  /** The caller's whole flag set at once, for a list that filters on several (the brand list). */
  def evaluatorFor(user: UserId): Future[FeatureFlag => Boolean] =
    tierOf(user)
      .map(tier => (flag: FeatureFlag) => tier.exists(resolver.isOn(flag, _)))
      .recover { case NonFatal(_) => (_: FeatureFlag) => false }

  /** `Right(())` when `flag` is on for `user`; otherwise the `403 FEATURE_OFF` refusal `ServiceResponse` renders as `{message, code}`. */
  def require(flag: FeatureFlag, user: UserId, refusal: AuthRefusal): Future[Either[ServiceError, Unit]] =
    isOn(flag, user).map(on => if (on) Right(()) else Left(ServiceError.AuthRefused(refusal)))
}

object FeatureGate {

  /** The ONE tier lookup (C2): a user's current tier by id, read from the user row. `Main` (the token wiring) and `ApiRoutesCoreWiring`
   *  (the routes' gate) both use it, so no wiring site writes its own. */
  def tierLookup(userRepo: UserRepository): UserId => Future[Option[UserTier]] =
    id => userRepo.findById(id).map(_.map(_.tier))(ExecutionContext.parasitic)

  /** Every flag off for everyone (the shipped default resolver, no readable tier): what a service gets when nothing wired a gate. */
  val Closed: FeatureGate = new FeatureGate(FeatureFlagResolver.default, _ => Future.successful(None))
}
