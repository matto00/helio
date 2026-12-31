package com.helio.services.insights

import com.helio.domain.insights._
import com.helio.domain.model._
import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.testsupport._
import com.helio.infrastructure.persistence.pipelines.NodeSnapshotRepository
import com.helio.services.pipelines.TriggerSource
import java.util.UUID
import slick.jdbc.PostgresProfile.api._
import spray.json.JsObject
import java.time.{Duration, Instant}
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}

/** HEL-1743: the render guards (dry/failed runs, throttle, digest skip, ER1). */
class InsightRenderGuardsSpec extends InsightRenderServiceSpecBase {

  "the guards" should {

    // 4.3
    "make zero sends for a free-tier owner and keep ONE skipped_quota row however often data changes, by every trigger" in {
      val fx = seedFx(tier = "free")
      val (svc, trigger, runs, model) = wired()
      for (i <- 1 to 3) {
        setAmounts(fx, Seq(s"${i * 100}", s"${i * 100 + 1}"))
        realRun(runs, fx) shouldBe a[Right[_, _]]
        trigger.settle(i)
      }
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual)) shouldBe Right(InsightRefreshAccepted(fx.insight.value, started = true))
      until("manual row stamped")(rowsOf(fx.insight).exists(_.trigger == InsightTrigger.Manual))
      shiftedClock.advance(Duration.ofDays(2))
      val daily = seedFx(tier = "free", insightConfig = """{"refresh":"daily"}""")
      awaitDb(db.run(sqlu"DELETE FROM outputs WHERE kind = 'insight' AND id NOT IN (${fx.insight.value}, ${daily.insight.value})"))
      awaitDb(svc.tickPass(shiftedClock.now()))
      model.sends shouldBe 0
      val rows = rowsOf(fx.insight)
      rows should have size 1
      rows.head.status shouldBe InsightStatus.SkippedQuota
      rows.head.model shouldBe None
      counterOf(fx.owner) shouldBe 0
      rowsOf(daily.insight).foreach(_.status shouldBe InsightStatus.SkippedQuota)
    }

    // 4.4
    "make one send for ten identical real runs, leaving one ok and one coalesced skipped_unchanged row" in {
      val fx = seedFx()
      val (_, trigger, runs, model) = wired()
      var tenthStart = Instant.EPOCH
      for (i <- 1 to 10) {
        shiftedClock.advance(Duration.ofHours(2))
        tenthStart = shiftedClock.now()
        realRun(runs, fx) shouldBe a[Right[_, _]]
        trigger.settle(i)
      }
      model.sends shouldBe 1
      val rows = rowsOf(fx.insight)
      rows.map(_.status) shouldBe Vector(InsightStatus.Ok, InsightStatus.SkippedUnchanged)
      rows.last.inputTokens shouldBe None
      rows.last.createdAt.toEpochMilli should be >= tenthStart.toEpochMilli
    }

    // 4.5
    "throttle a changed-data render within the hour with no row, then catch it up from the tick pass" in {
      val fx = seedFx()
      val (svc, trigger, runs, model) = wired()
      realRun(runs, fx); trigger.settle(1)
      setAmounts(fx, Seq("500", "600"))
      realRun(runs, fx); trigger.settle(2)
      model.sends shouldBe 1
      rowsOf(fx.insight) should have size 1
      shiftedClock.advance(Duration.ofMinutes(61))
      isolate(fx)
      awaitDb(svc.tickPass(shiftedClock.now()))
      model.sends shouldBe 2
      amountsRead(model.requests(1).user) shouldBe Set(500.0, 600.0)
      rowsOf(fx.insight).map(_.status) shouldBe Vector(InsightStatus.Ok, InsightStatus.Ok)
    }

    "call a failing model at most once an hour, recording the requested model on the failed row" in {
      val fx = seedFx()
      val (_, trigger, runs, model) = wired()
      model.behaviour = _ => Future.successful(Left(InsightModelFailure.Transport("down")))
      realRun(runs, fx); trigger.settle(1)
      setAmounts(fx, Seq("7", "8"))
      realRun(runs, fx); trigger.settle(2)
      model.sends shouldBe 1
      val rows = rowsOf(fx.insight)
      rows should have size 1
      rows.head.status shouldBe InsightStatus.Failed
      rows.head.model shouldBe Some(ClaudeModelCatalog.HaikuId)
    }

    // HEL-2258: a live pipeline runs every few seconds with new data; its on_run insight must not.
    "keep an on_run insight of a live pipeline to its hourly throttle over repeated live runs" in {
      val fx = seedFx(tier = "owner")
      awaitDb(db.run(sqlu"""INSERT INTO pipeline_schedules (id, pipeline_id, kind, expression, enabled, timezone)
                            VALUES (${UUID.randomUUID().toString}, ${fx.pid.value}, 'interval', '5s', true, 'UTC')"""))
      val (_, trigger, runs, model) = wired()
      for (i <- 1 to 4) {
        setAmounts(fx, Seq(s"${i * 100}"))
        awaitDb(runs.submit(fx.pid, isDry = false, asOwner(fx), TriggerSource.Live)) shouldBe a[Right[_, _]]
        trigger.settle(i)
      }

      model.sends shouldBe 1
      rowsOf(fx.insight) should have size 1
    }

    "let a manual refresh bypass the throttle but not the digest skip" in {
      val fx = seedFx()
      val (svc, trigger, runs, model) = wired()
      realRun(runs, fx); trigger.settle(1)
      setAmounts(fx, Seq("31", "32"))
      realRun(runs, fx); trigger.settle(2) // throttled: no send, no row
      model.sends shouldBe 1
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("second send")(model.sends == 2)
      until("manual ok row")(rowsOf(fx.insight).size == 2)
      rowsOf(fx.insight).last.trigger shouldBe InsightTrigger.Manual
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("unchanged row")(rowsOf(fx.insight).size == 3)
      model.sends shouldBe 2
      rowsOf(fx.insight).last.status shouldBe InsightStatus.SkippedUnchanged
    }

    // 4.16 / ER1: overlapping runs, the round-6 counterexample. Run 2's write phase BEGINS (its `last_run_at` value is taken) before
    // render 1 starts, and COMMITS after render 1 has read its inputs, so last_run_at(run 2) < render 1's start.
    "catch up a run whose write phase began before an earlier render started and committed after it read (ER1, overlapping)" in {
      val fx    = seedFx()
      val model = new FakeInsightModel
      val svc   = newService(model)
      // Run 1's render is held back until run 2 has begun its write phase.
      val releaseRender1 = Promise[Unit]()
      val delayed = new InsightRunTrigger {
        override def afterRunSucceeded(p: PipelineId, r: PipelineRunId): Future[Unit] = releaseRender1.future.flatMap(_ => svc.afterRunSucceeded(p, r))
      }
      val trigger1 = new RecordingTrigger(delayed)
      setAmounts(fx, Seq("10", "20"))
      realRun(runsWith(trigger1), fx) shouldBe a[Right[_, _]]
      // Run 2 stops at its snapshot commit (after `last_run_at`'s instant was taken at the start of its write phase).
      val reached    = Promise[Unit]()
      val commitGate = Promise[Unit]()
      val gated = new NodeSnapshotRepository(ctx)(harnessEc) {
        override def replaceForOutputs(
            pipelineId: String, nodeStepId: Option[String], rows: Seq[JsObject], explicitRootId: Option[String],
            guard: Option[DBIO[Unit]], andThen: Set[String] => DBIO[Unit]
        ): Future[Set[String]] = { reached.trySuccess(()); commitGate.future.flatMap(_ => super.replaceForOutputs(pipelineId, nodeStepId, rows, explicitRootId, guard, andThen)) }
      }
      val trigger2 = new RecordingTrigger(svc)
      setAmounts(fx, Seq("111", "222"))
      val run2 = runsWith(trigger2, snapshots = gated).submit(fx.pid, isDry = false, asOwner(fx))
      Await.result(reached.future, 15.seconds)
      Thread.sleep(50)
      releaseRender1.success(()) // render 1 starts NOW, after run 2's write phase began, and reads run 1's committed data
      trigger1.settle(1)
      model.sends shouldBe 1
      amountsRead(model.requests.head.user) shouldBe Set(10.0, 20.0) // run 1's data only
      commitGate.success(()) // run 2 commits after render 1 read its inputs
      awaitDb(run2) shouldBe a[Right[_, _]]
      trigger2.settle(1) // render 2 is throttled (a model call within the hour): no send, no row
      model.sends shouldBe 1
      rowsOf(fx.insight) should have size 1
      shiftedClock.advance(Duration.ofHours(2))
      isolate(fx)
      awaitDb(svc.tickPass(shiftedClock.now()))
      model.sends shouldBe 2
      amountsRead(model.requests(1).user) shouldBe Set(111.0, 222.0)
      shiftedClock.advance(Duration.ofMinutes(20)) // next aligned bucket: nothing is due any more
      awaitDb(svc.tickPass(shiftedClock.now()))
      model.sends shouldBe 2
    }

    // 4.16 / ER1: a success followed by a failed run.
    "catch up a throttled success even though a failed run came after it (ER1, success then failed)" in {
      val fx = seedFx()
      val (svc, trigger, runs, model) = wired()
      realRun(runs, fx); trigger.settle(1)
      setAmounts(fx, Seq("901", "902"))
      realRun(runs, fx); trigger.settle(2)
      model.sends shouldBe 1
      breakPipeline(fx)
      realRun(runs, fx) shouldBe a[Left[_, _]]
      shiftedClock.advance(Duration.ofHours(2))
      isolate(fx)
      awaitDb(svc.tickPass(shiftedClock.now()))
      model.sends shouldBe 2
      amountsRead(model.requests(1).user) shouldBe Set(901.0, 902.0)
    }
  }
}
