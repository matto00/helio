package com.helio.services.insights

import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.Materializer
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.actor.typed.ActorSystem
import com.helio.services.pipelines.draftpreview.DraftPreviewService
import com.helio.api.routes.pipelines.PipelineRunRegistry
import com.helio.domain.insights._
import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.testsupport._
import org.scalatest.exceptions.TestFailedException
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.io.Source

/** HEL-1743: a real run through the production run path, and the HEL-1918 prompt data helper. */
class InsightRenderRunSpec extends InsightRenderServiceSpecBase {

  "the prompt data helper (HEL-1918)" should {

    // The verbatim CI prompt of main run 46598503208 attempt 1: render 1 read run 1's data {10, 20}, and an Output id contains "222".
    "read only the amount cells of a replayed CI prompt, whatever digits its ids and timestamps contain" in {
      val src = Source.fromResource("insights/er1-overlapping-ci-prompt-run-46598503208.txt")
      val prompt = try src.mkString finally src.close()
      prompt should include("9222") // the id that made a whole-prompt digit check collide
      amountsRead(prompt) shouldBe Set(10.0, 20.0)
    }

    "fail loudly, not return an empty set, when the data tags are missing" in {
      val thrown = intercept[TestFailedException](amountsRead("no data block here"))
      thrown.getMessage should include(InsightPrompts.OpenTag)
    }
  }

  "a real run" should {

    "render an on_run insight once it has succeeded, recording the requested model, tokens and cost" in {
      val fx = seedFx()
      val (_, trigger, runs, model) = wired()
      realRun(runs, fx) shouldBe a[Right[_, _]]
      trigger.settle(1)
      model.sends shouldBe 1
      val row = rowsOf(fx.insight).head
      row.status shouldBe InsightStatus.Ok
      row.trigger shouldBe InsightTrigger.OnRun
      row.runId should not be empty
      row.model shouldBe Some(ClaudeModelCatalog.HaikuId)
      row.inputTokens shouldBe Some(120)
      row.costMicros should not be empty
    }

    // 4.1: the hook is outside the writes chain. The render hangs for a long time; the run, its returned future and its `succeeded`
    // event must all be complete WHILE the render is still in flight (a hook inside the chain would hold the run until it ends).
    "complete the run and publish succeeded while the render is still in flight (hook outside the writes chain)" in {
      val fx       = seedFx()
      val baseline = seedFx(withInsight = false)
      val typed: ActorSystem[Any] = ActorSystem(Behaviors.empty[Any], "insight-render-spec")
      try {
        val registry = new PipelineRunRegistry()(typed)
        val model    = new FakeInsightModel
        val (promise, hang) = hanging()
        model.behaviour = hang
        val svc  = newService(model, cfg = InsightRenderConfig(timeout = 60.seconds))
        val runs = runsWith(new RecordingTrigger(svc), registry)
        def events(f: Fx): Vector[String] = {
          val seen = registry.subscribe(f.pid.value).map(_.status).runWith(Sink.seq)(Materializer(typed))
          realRun(runs, f) shouldBe a[Right[_, _]]
          Await.result(seen, 10.seconds).toVector
        }
        val withHang = events(fx) // returns only if the run and its terminal event completed
        until("render in flight")(model.sends == 1)
        rowsOf(fx.insight) shouldBe empty // the render has not finished, yet the run already has
        val without = events(baseline)
        withHang shouldBe without
        withHang.last shouldBe "succeeded"
        promise.success(Right(InsightModelResponse("Late text.", FakeInsightModel.Usage, ClaudeModelCatalog.HaikuId)))
        until("render row")(rowsOf(fx.insight).size == 1)
      } finally typed.terminate()
    }

    "record a failed row, and write nothing late, when a never-answering model hits the render timeout" in {
      val fx = seedFx()
      val model = new FakeInsightModel
      val (promise, hang) = hanging()
      model.behaviour = hang
      val svc  = newService(model, cfg = InsightRenderConfig(timeout = 600.millis))
      val runs = runsWith(new RecordingTrigger(svc))
      realRun(runs, fx) shouldBe a[Right[_, _]]
      until("timeout row")(rowsOf(fx.insight).nonEmpty)
      val row = rowsOf(fx.insight).head
      row.status shouldBe InsightStatus.Failed
      row.model shouldBe Some(ClaudeModelCatalog.HaikuId)
      promise.success(Right(InsightModelResponse("Late text.", FakeInsightModel.Usage, ClaudeModelCatalog.HaikuId)))
      Thread.sleep(400)
      rowsOf(fx.insight) should have size 1
    }

    "stay succeeded and record a failed attempt when the model throws" in {
      val fx = seedFx()
      val (_, trigger, runs, model) = wired()
      model.behaviour = _ => throw new IllegalStateException("boom")
      realRun(runs, fx) shouldBe a[Right[_, _]]
      trigger.settle(1)
      val row = rowsOf(fx.insight).head
      row.status shouldBe InsightStatus.Failed
      row.model shouldBe Some(ClaudeModelCatalog.HaikuId)
    }

    // HEL-1743 cycle 2 (known issue 3): a failure after a call still spent tokens, so its row records them and the cost.
    "record the usage and cost of a failed render that reached the model" in {
      val fx = seedFx()
      val (_, trigger, runs, model) = wired()
      model.behaviour = _ => Future.successful(Left(InsightModelFailure.NoAnswer("max_tokens", InsightUsage(4, 400, 1136, 0), Some(ClaudeModelCatalog.HaikuId))))
      realRun(runs, fx); trigger.settle(1)
      val row = rowsOf(fx.insight).head
      row.status shouldBe InsightStatus.Failed
      row.model shouldBe Some(ClaudeModelCatalog.HaikuId)
      (row.inputTokens, row.outputTokens, row.cacheCreationTokens) shouldBe ((Some(4), Some(400), Some(1136)))
      row.costMicros shouldBe InsightPriceTable.Default.costMicros(ClaudeModelCatalog.HaikuId, InsightUsage(4, 400, 1136, 0))
      row.costMicros should not be empty
    }

    // 4.2
    "never render for a dry run" in {
      val fx = seedFx()
      val (_, trigger, runs, model) = wired()
      awaitDb(runs.submit(fx.pid, isDry = true, asOwner(fx))) shouldBe a[Right[_, _]]
      Thread.sleep(300)
      trigger.calls.get shouldBe 0
      model.sends shouldBe 0
      rowsOf(fx.insight) shouldBe empty
    }

    "never render for a failed run" in {
      val fx = seedFx()
      breakPipeline(fx)
      val (_, trigger, runs, model) = wired()
      realRun(runs, fx) shouldBe a[Left[_, _]]
      Thread.sleep(300)
      trigger.calls.get shouldBe 0
      model.sends shouldBe 0
    }

    "not have a draft preview path to a render" in {
      val params = classOf[DraftPreviewService].getConstructors.flatMap(_.getParameterTypes)
      params.exists(c => classOf[InsightRunTrigger].isAssignableFrom(c) || c == classOf[InsightRenderService]) shouldBe false
    }
  }
}
