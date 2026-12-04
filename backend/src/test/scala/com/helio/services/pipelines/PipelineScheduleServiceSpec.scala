package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineScheduleService
import com.helio.domain.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import java.time.Instant
import java.util.UUID

/** HEL-414 — `PipelineScheduleService` cron/interval/timezone validation
 *  (valid + invalid), absent-`enabled` normalization, and not-found/not-owned
 *  ACL behavior against the parent pipeline. */
class PipelineScheduleServiceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with PipelineScheduleServiceSupport {


  "PipelineScheduleService.put" should {

    "create a schedule for a pipeline the caller owns (valid cron)" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(), user1))

      result match {
        case Right(schedule) =>
          schedule.pipelineId shouldBe pid
          schedule.kind shouldBe ScheduleKind.Cron
          schedule.expression shouldBe "*/5 * * * *"
          schedule.enabled shouldBe true
          schedule.timezone shouldBe "UTC"
        case other => fail(s"Expected Right, got: $other")
      }
    }

    "create a schedule with a valid interval expression" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(kind = "interval", expression = "30m"), user1))

      result match {
        case Right(schedule) =>
          schedule.kind shouldBe ScheduleKind.Interval
          schedule.expression shouldBe "30m"
        case other => fail(s"Expected Right, got: $other")
      }
    }

    "normalize an absent `enabled` field to true" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(enabled = None), user1))

      result match {
        case Right(schedule) => schedule.enabled shouldBe true
        case other            => fail(s"Expected Right, got: $other")
      }
    }

    "replace an existing schedule on a second call, preserving the id" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val created = await(service.put(pid, putReq(expression = "0 * * * *"), user1)).getOrElse(fail("expected Right"))
      val replaced = await(service.put(pid, putReq(expression = "0 0 * * *"), user1)).getOrElse(fail("expected Right"))

      replaced.id shouldBe created.id
      replaced.expression shouldBe "0 0 * * *"
    }

    "reject an unknown kind" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(kind = "weekly"), user1))
      result match {
        case Left(ServiceError.BadRequest(_)) => succeed
        case other                             => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject a cron expression with the wrong field count" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(expression = "* * * *"), user1))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("5")
        case other                               => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject a cron expression with an out-of-range value" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      // Minute field max is 59.
      val result = await(service.put(pid, putReq(expression = "60 * * * *"), user1))
      result match {
        case Left(ServiceError.BadRequest(_)) => succeed
        case other                             => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject a cron expression with a non-numeric/non-wildcard token" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(expression = "abc * * * *"), user1))
      result match {
        case Left(ServiceError.BadRequest(_)) => succeed
        case other                             => fail(s"Expected BadRequest, got: $other")
      }
    }

    "accept a valid cron expression using list/range/step syntax" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(expression = "0,15,30,45 8-18 */2 1,6 1-5"), user1))
      result match {
        case Right(_) => succeed
        case other    => fail(s"Expected Right, got: $other")
      }
    }

    "reject an interval expression that is not a positive <n><unit> token" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(kind = "interval", expression = "0m"), user1))
      result match {
        case Left(ServiceError.BadRequest(_)) => succeed
        case other                             => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject an interval expression with an unsupported unit" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(kind = "interval", expression = "5w"), user1))
      result match {
        case Left(ServiceError.BadRequest(_)) => succeed
        case other                             => fail(s"Expected BadRequest, got: $other")
      }
    }

    "reject an invalid timezone" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(timezone = "Not/AZone"), user1))
      result match {
        case Left(ServiceError.BadRequest(msg)) => msg should include("timezone")
        case other                               => fail(s"Expected BadRequest, got: $other")
      }
    }

    "return NotFound for an unknown pipeline id" in {
      val result = await(service.put(PipelineId(UUID.randomUUID().toString), putReq(), user1))
      result shouldBe Left(ServiceError.NotFound("Pipeline not found"))
    }

    "return NotFound for a pipeline owned by a different user, and create no schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)

      val result = await(service.put(pid, putReq(), user2))
      result shouldBe Left(ServiceError.NotFound("Pipeline not found"))

      await(service.find(pid, user1)) shouldBe Left(ServiceError.NotFound("Pipeline schedule not found"))
    }

    // ── HEL-415 design-gate finding: reset next_run_at on cadence change ──

    "reset next_run_at to unset when the expression changes on an existing schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(expression = "0 * * * *"), user1))
      // Simulate the scheduler having already computed a next_run_at for the
      // original cadence (put itself never computes one — HEL-415's tick()
      // does).
      await(scheduleRepo.updateAfterTickInternal(
        await(service.find(pid, user1)).getOrElse(fail("expected Right")).id,
        nextRunAt = Some(Instant.parse("2026-06-01T00:00:00Z")),
        lastRunAt = None
      ))

      val edited = await(service.put(pid, putReq(expression = "0 0 * * *"), user1)).getOrElse(fail("expected Right"))

      edited.expression shouldBe "0 0 * * *"
      edited.nextRunAt shouldBe None
    }

    "reset next_run_at to unset when the kind changes on an existing schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(kind = "cron", expression = "0 * * * *"), user1))
      await(scheduleRepo.updateAfterTickInternal(
        await(service.find(pid, user1)).getOrElse(fail("expected Right")).id,
        nextRunAt = Some(Instant.parse("2026-06-01T00:00:00Z")),
        lastRunAt = None
      ))

      val edited = await(service.put(pid, putReq(kind = "interval", expression = "30m"), user1)).getOrElse(fail("expected Right"))

      edited.kind shouldBe ScheduleKind.Interval
      edited.nextRunAt shouldBe None
    }

    "reset next_run_at to unset when the timezone changes on an existing schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(timezone = "UTC"), user1))
      await(scheduleRepo.updateAfterTickInternal(
        await(service.find(pid, user1)).getOrElse(fail("expected Right")).id,
        nextRunAt = Some(Instant.parse("2026-06-01T00:00:00Z")),
        lastRunAt = None
      ))

      val edited = await(service.put(pid, putReq(timezone = "America/New_York"), user1)).getOrElse(fail("expected Right"))

      edited.timezone shouldBe "America/New_York"
      edited.nextRunAt shouldBe None
    }

    "preserve an already-computed next_run_at when only unrelated fields (e.g. enabled) change" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(expression = "0 * * * *", enabled = Some(true)), user1))
      val computedNext = Instant.parse("2026-06-01T00:00:00Z")
      await(scheduleRepo.updateAfterTickInternal(
        await(service.find(pid, user1)).getOrElse(fail("expected Right")).id,
        nextRunAt = Some(computedNext),
        lastRunAt = None
      ))

      val edited = await(service.put(pid, putReq(expression = "0 * * * *", enabled = Some(false)), user1)).getOrElse(fail("expected Right"))

      edited.enabled shouldBe false
      edited.nextRunAt shouldBe Some(computedNext)
    }
  }

  "PipelineScheduleService.find" should {

    "return NotFound when the pipeline has no schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.find(pid, user1)) shouldBe Left(ServiceError.NotFound("Pipeline schedule not found"))
    }

    "return the schedule for the owner" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(), user1))

      val result = await(service.find(pid, user1))
      result match {
        case Right(schedule) => schedule.pipelineId shouldBe pid
        case other             => fail(s"Expected Right, got: $other")
      }
    }

    "return NotFound for a pipeline owned by a different user" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(), user1))

      await(service.find(pid, user2)) shouldBe Left(ServiceError.NotFound("Pipeline not found"))
    }
  }

  "PipelineScheduleService.find for a grantee (HEL-1837)" should {

    // The barrier this pins is `findByPipelineId`'s explicit `pipeline.ownerId === user` JOIN (RLS is bypassed
    // in dev/CI), which returns None for a non-owner; `find` must read through the authorized internal variant.
    def grantRole(pid: PipelineId, role: String): Unit = {
      import PostgresProfile.api._
      await(db.run(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('pipeline', ${pid.value}, $granteeId::uuid, $role, now())"""
      ))
    }

    for (role <- Seq("editor", "viewer")) {
      s"return the owner's schedule to a $role grantee" in {
        cleanDb(); seedUsers()
        val pid = seedPipeline(owner1Id)
        val created = await(service.put(pid, putReq(expression = "0 9 * * 1-5"), user1)).toOption.get
        grantRole(pid, role)

        await(service.find(pid, grantee)).map(s => (s.id, s.expression)) shouldBe Right((created.id, "0 9 * * 1-5"))
      }
    }

    "return NotFound (schedule) for a grantee when the pipeline has no schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      grantRole(pid, "viewer")
      await(service.find(pid, grantee)) shouldBe Left(ServiceError.NotFound("Pipeline schedule not found"))
    }

    "keep put and delete owner-only for a grantee" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      val created = await(service.put(pid, putReq(), user1)).toOption.get
      grantRole(pid, "editor")

      await(service.put(pid, putReq(expression = "0 1 * * *"), grantee)) shouldBe Left(ServiceError.NotFound("Pipeline not found"))
      await(service.delete(pid, grantee)) shouldBe Left(ServiceError.NotFound("Pipeline not found"))
      await(service.find(pid, user1)).map(s => (s.id, s.expression)) shouldBe Right((created.id, "*/5 * * * *"))
    }
  }

  "PipelineScheduleService.delete" should {

    "delete a schedule owned by the caller" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(), user1))

      await(service.delete(pid, user1)) shouldBe Right(())
      await(service.find(pid, user1)) shouldBe Left(ServiceError.NotFound("Pipeline schedule not found"))
    }

    "return NotFound when no schedule exists" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.delete(pid, user1)) shouldBe Left(ServiceError.NotFound("Pipeline schedule not found"))
    }

    "return NotFound for a pipeline owned by a different user, and not delete the schedule" in {
      cleanDb(); seedUsers()
      val pid = seedPipeline(owner1Id)
      await(service.put(pid, putReq(), user1))

      await(service.delete(pid, user2)) shouldBe Left(ServiceError.NotFound("Pipeline not found"))
      await(service.find(pid, user1)) shouldBe a[Right[_, _]]
    }
  }
}
