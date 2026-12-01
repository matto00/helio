package com.helio.services.insights

import com.helio.domain.insights._
import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.testsupport._
import java.time.Instant
import scala.concurrent.Future

/** HEL-1743: render coalescing and the scheduler tick pass. */
class InsightRenderCoalescingTickSpec extends InsightRenderServiceSpecBase {

  "coalescing" should {

    "never move a row's stamp backwards (an overlapping render that started earlier)" in {
      val fx = seedFx()
      val t  = Instant.parse("2031-05-05T10:00:00Z")
      val id = awaitDb(insightRepo.insertReturningId(OutputInsightInsert(fx.insight.value, fx.pid.value, None, InsightTrigger.OnRun, InsightStatus.SkippedQuota, None, createdAt = t.plusSeconds(600))))
      awaitDb(insightRepo.coalesce(id, t, InsightTrigger.Manual, None, None))
      rowsOf(fx.insight).head.createdAt shouldBe t.plusSeconds(600)
      awaitDb(insightRepo.coalesce(id, t.plusSeconds(1200), InsightTrigger.Daily, None, None))
      rowsOf(fx.insight).head.createdAt shouldBe t.plusSeconds(1200)
      rowsOf(fx.insight).head.trigger shouldBe InsightTrigger.Daily
    }
  }

  "coalescing (ER2)" should {

    // 4.15 / 4.17
    "merge a no-model failed row only into a newest row that is also a no-model failed" in {
      val fx = seedFx()
      val model = new FakeInsightModel
      val keyless = newService(model, available = false)
      awaitDb(keyless.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("first")(rowsOf(fx.insight).nonEmpty)
      awaitDb(keyless.refresh(fx.insight, asOwner(fx), InsightTrigger.Pin))
      until("coalesced")(rowsOf(fx.insight).headOption.exists(_.trigger == InsightTrigger.Pin))
      rowsOf(fx.insight) should have size 1
    }

    "never alter a failed row that carries a model, tokens or cost, and insert a new row instead" in {
      val fx = seedFx()
      val model = new FakeInsightModel
      model.behaviour = _ => Future.successful(Left(InsightModelFailure.Transport("down")))
      val working = newService(model)
      awaitDb(working.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("modelled failed")(rowsOf(fx.insight).nonEmpty)
      val before = rowsOf(fx.insight).head
      val keyless = newService(new FakeInsightModel, available = false)
      awaitDb(keyless.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("second row")(rowsOf(fx.insight).size == 2)
      val rows = rowsOf(fx.insight)
      rows.head shouldBe before
      rows.last.model shouldBe None
    }
  }

  "the tick pass" should {

    // 4.8
    "render a daily insight once, at the 06:00 UTC bucket, and never again that day" in {
      val fx = seedFx(insightConfig = """{"refresh":"daily"}""")
      val (svc, _, _, model) = wired()
      isolate(fx)
      val day = Instant.parse("2031-03-04T00:00:00Z")
      awaitDb(svc.tickPass(day.plusSeconds(5 * 3600 + 59 * 60)))
      model.sends shouldBe 0
      awaitDb(svc.tickPass(day.plusSeconds(6 * 3600)))
      model.sends shouldBe 1
      rowsOf(fx.insight).head.trigger shouldBe InsightTrigger.Daily
      awaitDb(svc.tickPass(day.plusSeconds(6 * 3600 + 10 * 60)))
      awaitDb(svc.tickPass(day.plusSeconds(6 * 3600 + 30 * 60)))
      model.sends shouldBe 1
    }

    "render once when two service instances run the pass concurrently" in {
      val fx = seedFx(insightConfig = """{"refresh":"daily"}""")
      val model = new FakeInsightModel
      val (gatePromise, hang) = hanging()
      model.behaviour = hang
      isolate(fx)
      val a = newService(model); val b = newService(model)
      val now = Instant.parse("2031-03-05T06:00:00Z")
      val fa = a.tickPass(now)
      until("first instance sending")(model.sends == 1)
      awaitDb(b.tickPass(now))
      model.sends shouldBe 1
      gatePromise.success(Right(InsightModelResponse("Once.", FakeInsightModel.Usage, ClaudeModelCatalog.HaikuId)))
      awaitDb(fa)
      model.sends shouldBe 1
      rowsOf(fx.insight) should have size 1
    }

    "skip the bucket when another session holds the lock" in {
      val fx = seedFx(insightConfig = """{"refresh":"daily"}""")
      val (svc, _, _, model) = wired()
      isolate(fx)
      val conn = embeddedPostgres.getPostgresDatabase.getConnection
      try {
        conn.createStatement().execute(s"SELECT pg_advisory_lock(${InsightRenderService.LockKey})")
        awaitDb(svc.tickPass(Instant.parse("2031-03-06T06:00:00Z")))
        model.sends shouldBe 0
      } finally conn.close()
      rowsOf(fx.insight) shouldBe empty
    }
  }
}
