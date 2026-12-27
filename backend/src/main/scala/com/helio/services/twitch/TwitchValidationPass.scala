package com.helio.services.twitch

import com.helio.domain.model.UserTier
import com.helio.infrastructure.persistence.twitch.TwitchGrantRepository
import org.slf4j.LoggerFactory

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-2257 D6: one background validation pass. Four workers each claim one due grant when they are ready to send, check it and repeat, until none
 *  is due or the pass has made 50 claims, so a backlog drains at 50 a pass and not in a burst. Only owners whose tier has `twitchSource` on are
 *  claimed; with no tier on (or no Twitch settings) a pass makes no query and no call. */
class TwitchValidationPass(
    grants: TwitchGrantRepository,
    provider: TwitchTokenProvider,
    tiersOn: () => Set[UserTier]
)(implicit ec: ExecutionContext) {

  private val log        = LoggerFactory.getLogger(classOf[TwitchValidationPass])
  private val Workers    = 4
  private val MaxClaims  = 50

  /** The number of grants this pass claimed. */
  def run(): Future[Int] = {
    val tiers = tiersOn().map(UserTier.asString)
    if (tiers.isEmpty) Future.successful(0)
    else {
      val permits = new AtomicInteger(MaxClaims)
      def worker(made: Int): Future[Int] =
        if (permits.getAndDecrement() <= 0) Future.successful(made)
        else {
          val claim = UUID.randomUUID()
          grants.claimDueValidation(tiers, claim).flatMap {
            case None => Future.successful(made)
            case Some(userId) =>
              provider
                .validateClaimed(userId, claim)
                .recover { case NonFatal(e) => log.warn("A Twitch validation failed ({})", e.getClass.getName) }
                .flatMap(_ => worker(made + 1))
          }
        }
      Future.sequence(Vector.fill(Workers)(worker(0))).map(_.sum)
    }
  }
}
