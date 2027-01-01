package com.helio.infrastructure.persistence.alerts

import com.helio.infrastructure.persistence.alerts.AlertEventRepository
import com.helio.domain.model._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant

/** HEL-455 — `AlertEventRepository` dedup/upsert contract (all four `ReFire`
 *  branches via `upsertFiringInternal`), owner-scoped RLS, `applyTransition`,
 *  and cascade delete from `alert_rules`. */
class AlertEventRepositorySpec extends AnyWordSpec with Matchers with AlertEventRepositorySupport {

  "AlertEventRepository.upsertFiringInternal" should {

    "create a new firing event when no active event exists" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)

      val event = awaitEvent(aeRepo.upsertFiringInternal(
        rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning
      ))

      event.state shouldBe AlertEventState.Firing
      event.firstFiredAt shouldBe event.lastEvaluatedAt
      event.acknowledgedAt shouldBe None
      event.resolvedAt shouldBe None
      event.snoozedUntil shouldBe None
    }

    "re-breach while firing updates in place (dedup)" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)

      val first = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      // Re-fetch the persisted `firstFiredAt` (rather than using `first`'s
      // in-memory value) so both sides of the comparison below have been
      // through the same Postgres TIMESTAMPTZ round-trip — see the
      // "re-breach while acknowledged" test's comment for why.
      val firstFiredAtPersisted = await(aeRepo.findByIdOwned(first.id, user1)).getOrElse(fail("expected Some")).firstFiredAt
      val second = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(20), Some("run-2"), Severity.Critical))

      second.id shouldBe first.id
      second.state shouldBe AlertEventState.Firing
      second.value shouldBe JsNumber(20)
      second.severity shouldBe Severity.Critical
      second.firstFiredAt shouldBe firstFiredAtPersisted

      val all = await(aeRepo.findAll(owner1, None))
      all should have size 1
    }

    "re-breach while acknowledged updates in place without changing state/acknowledgedAt" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Acknowledge, user1))
      // Re-fetch the persisted `acknowledgedAt` (rather than using the value
      // `applyTransition` returned in-memory) so both sides of the comparison
      // below have been through the same Postgres TIMESTAMPTZ round-trip —
      // comparing an in-memory (nanosecond) `Instant.now()` to a persisted
      // one can differ by 1 microsecond (the JDBC driver rounds, Java's
      // `truncatedTo` truncates), which is not the dedup behavior under test.
      val ackedAtPersisted = await(aeRepo.findByIdOwned(fired.id, user1)).getOrElse(fail("expected Some")).acknowledgedAt

      val reFired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(30), Some("run-2"), Severity.Critical))

      reFired.id shouldBe fired.id
      reFired.state shouldBe AlertEventState.Acknowledged
      reFired.acknowledgedAt shouldBe ackedAtPersisted
      reFired.value shouldBe JsNumber(30)
      reFired.severity shouldBe Severity.Critical

      val all = await(aeRepo.findAll(owner1, None))
      all should have size 1
    }

    "re-breach while snoozed (not expired) updates in place without changing state/snoozedUntil" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      val until = Instant.now().plusSeconds(3600)
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Snooze(until), user1))
      // Re-fetch the persisted `snoozedUntil` (rather than comparing to the
      // in-memory `until`) so both sides of the comparison below have been
      // through the same Postgres TIMESTAMPTZ round-trip — see the
      // "re-breach while acknowledged" test's comment for why.
      val snoozedUntilPersisted = await(aeRepo.findByIdOwned(fired.id, user1)).getOrElse(fail("expected Some")).snoozedUntil

      val reFired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(40), Some("run-2"), Severity.Info))

      reFired.id shouldBe fired.id
      reFired.state shouldBe AlertEventState.Snoozed
      reFired.snoozedUntil shouldBe snoozedUntilPersisted
      reFired.value shouldBe JsNumber(40)

      val all = await(aeRepo.findAll(owner1, None))
      all should have size 1
    }

    "re-breach while snoozed (expired) flips to firing and clears snoozedUntil" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      val expiredUntil = Instant.now().minusSeconds(3600)
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Snooze(expiredUntil), user1))

      val reFired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(50), Some("run-2"), Severity.Info))

      reFired.id shouldBe fired.id
      reFired.state shouldBe AlertEventState.Firing
      reFired.snoozedUntil shouldBe None
      reFired.value shouldBe JsNumber(50)

      val all = await(aeRepo.findAll(owner1, None))
      all should have size 1
    }

    "breach after resolve opens a new event" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Resolve, user1))

      val second = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(60), Some("run-2"), Severity.Warning))

      second.id should not be fired.id
      second.state shouldBe AlertEventState.Firing
      second.firstFiredAt should not be fired.firstFiredAt

      val all = await(aeRepo.findAll(owner1, None))
      all.map(_.id) should contain allOf (fired.id, second.id)
      all should have size 2
    }
  }

  "AlertEventRepository.findActiveByRule" should {
    "return None when the only event is resolved" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Resolve, user1))

      await(aeRepo.findActiveByRule(rule.id)) shouldBe None
    }

    "return the active event when one is firing" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))

      await(aeRepo.findActiveByRule(rule.id)).map(_.id) shouldBe Some(fired.id)
    }
  }

  "AlertEventRepository.resolveInternal" should {

    "resolve an active firing event" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))

      val result = await(aeRepo.resolveInternal(rule.id))

      result shouldBe defined
      result.get.id shouldBe fired.id
      result.get.state shouldBe AlertEventState.Resolved
      result.get.resolvedAt shouldBe defined
    }

    "resolve an active acknowledged event" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Acknowledge, user1))

      val result = await(aeRepo.resolveInternal(rule.id))

      result shouldBe defined
      result.get.id shouldBe fired.id
      result.get.state shouldBe AlertEventState.Resolved
      result.get.resolvedAt shouldBe defined
    }

    "leave an active snoozed event untouched and return None (no illegal transition attempted)" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)
      val fired = awaitEvent(aeRepo.upsertFiringInternal(rule.id, owner1, rule.targetOutputId, JsNumber(10), Some("run-1"), Severity.Warning))
      val until = Instant.now().plusSeconds(3600)
      await(aeRepo.applyTransition(fired.id, AlertEventAction.Snooze(until), user1))

      val result = await(aeRepo.resolveInternal(rule.id))

      result shouldBe None
      val persisted = await(aeRepo.findByIdOwned(fired.id, user1)).getOrElse(fail("expected Some"))
      persisted.state shouldBe AlertEventState.Snoozed
      persisted.snoozedUntil shouldBe defined
    }

    "no-op (return None, no write) when no active event exists" in {
      cleanDb(); seedUsers()
      val rule = seedRule(owner1)

      await(aeRepo.resolveInternal(rule.id)) shouldBe None
    }
  }
}
