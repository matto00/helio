package com.helio.services.auth

import com.helio.api.protocols.auth.{UserPreferences, UserResponse}
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.model.User
import com.helio.infrastructure.persistence.auth.UserPreferenceRepository

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1715: where the wire `emailVerification` of a user comes from. */
trait EmailVerificationStates {
  def stateOf(user: User): Future[Option[String]]
}

object EmailVerificationStates {
  /** The server does not track verification: the field is omitted and the client shows nothing. Fixtures only. */
  val NotTracked: EmailVerificationStates = _ => Future.successful(None)
}

/** HEL-1574: the single place that builds the wire `UserResponse` for every user-returning auth response (`/me`,
 *  login, register, OAuth, MFA verify, beta redeem), so each carries `preferences` and the shell has its saved
 *  layout before it first renders. `None` repo (fixtures that predate the shell keys) keeps the old preference-less
 *  shape. HEL-1715: the same single place fills `emailVerification`. */
final class UserResponseAssembler(
    preferenceRepo: Option[UserPreferenceRepository],
    verification: EmailVerificationStates,
    // HEL-2216: required, no default, so no auth response can answer different `features` than `/me`.
    featureFlags: FeatureFlagResolver
)(implicit ec: ExecutionContext) {

  def preferencesOf(user: User): Future[Option[UserPreferences]] =
    preferenceRepo match {
      case Some(repo) =>
        repo.getPreferences(user.id).map { p =>
          Some(UserPreferences(p.accentColor, p.zoomLevels, p.contextListWidth, p.contextListCollapsed, p.typeStyle, p.density, p.motion, p.dashboardTabs, p.assistantModel, p.canvas))
        }
      case None => Future.successful(None)
    }

  def apply(user: User): Future[UserResponse] =
    for {
      prefs <- preferencesOf(user)
      state <- verification.stateOf(user)
    } yield UserResponse.fromDomain(user, prefs).copy(emailVerification = state, features = featureFlags.forTier(user.tier))
}
