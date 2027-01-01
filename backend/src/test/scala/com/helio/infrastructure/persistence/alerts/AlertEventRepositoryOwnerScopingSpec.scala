package com.helio.infrastructure.persistence.alerts

import com.helio.infrastructure.persistence.alerts.AlertEventRepository
import com.helio.domain.model._
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant

/** Part of the split of `AlertEventRepositorySpec`: see AlertEventRepositorySpec for the shared setup and rationale. */
class AlertEventRepositoryOwnerScopingSpec extends AnyWordSpec with Matchers with AlertEventRepositorySupport {

  "AlertEventRepository owner scoping (RLS)" should {

    "findByIdOwned excludes non-owned rows" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))

      await(aeRepo.findByIdOwned(fired.id, user1)) shouldBe defined
      await(aeRepo.findByIdOwned(fired.id, user2)) shouldBe None
    }

    "findAll returns only events owned by the given user" in {
      cleanDb(); seedUsers()
      val rule1 = seedRule(owner1)
      val rule2 = seedRule(owner2)
      val e1 = awaitEvent(aeRepo.upsertFiringInternal(rule1.id, owner1, rule1.targetOutputId, JsNumber(1), None, Severity.Warning))
      val e2 = awaitEvent(aeRepo.upsertFiringInternal(rule2.id, owner2, rule2.targetOutputId, JsNumber(2), None, Severity.Warning))

      val forOwner1 = await(aeRepo.findAll(owner1, None))
      forOwner1.map(_.id) should contain(e1.id)
      forOwner1.map(_.id) should not contain e2.id

      val forOwner2 = await(aeRepo.findAll(owner2, None))
      forOwner2.map(_.id) should contain only e2.id
    }

    "findAll(?state=firing) includes expired-snoozed events" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), None, Severity.Warning))
      val expiredUntil = Instant.now().minusSeconds(3600)
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Snooze(expiredUntil), user1))

      val firingList = await(aeRepo.findAll(owner1, Some(AlertEventState.Firing)))
      firingList.map(_.id) should contain(fired.id)
    }

    "findAll(?state=firing) excludes not-yet-expired-snoozed events" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), None, Severity.Warning))
      val futureUntil = Instant.now().plusSeconds(3600)
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Snooze(futureUntil), user1))

      val firingList = await(aeRepo.findAll(owner1, Some(AlertEventState.Firing)))
      firingList.map(_.id) should not contain fired.id
    }

    "applyTransition returns NotFound for a cross-user caller and leaves the row unchanged" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), None, Severity.Warning))

      val result = await(aeRepo.applyTransition(fired.id, AlertEventAction.Acknowledge, user2))
      result match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                          => fail(s"Expected Left(NotFound), got: $other")
      }
      await(aeRepo.findByIdOwned(fired.id, user1)).map(_.state) shouldBe Some(AlertEventState.Firing)
    }

    "applyTransition returns Conflict for an illegal transition and leaves the row unchanged" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), None, Severity.Warning))
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Resolve, user1))

      val result = await(aeRepo.applyTransition(fired.id, AlertEventAction.Acknowledge, user1))
      result match {
        case Left(ServiceError.Conflict(_)) => succeed
        case other                          => fail(s"Expected Left(Conflict), got: $other")
      }
      await(aeRepo.findByIdOwned(fired.id, user1)).map(_.state) shouldBe Some(AlertEventState.Resolved)
    }
  }

  "AlertEventRepository cascade delete" should {
    "deleting the parent alert_rules row removes its alert_events" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), None, Severity.Warning))

      await(arRepo.delete(rule.id, user1))

      await(aeRepo.findByIdOwned(fired.id, user1)) shouldBe None
    }
  }
}
