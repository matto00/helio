package com.helio.services.insights

import spray.json.JsonParser
import com.helio.services.ServiceError
import com.helio.domain.outputs.InsightConfig
import com.helio.domain.insights._
import com.helio.domain.model._
import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.testsupport._
import com.helio.domain.steps.{AssertConfig, LimitConfig, SortConfig, SortKey}
import spray.json.JsObject
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import scala.jdk.CollectionConverters._

/** HEL-1743: InsightRendered/latestFor, manual refresh and the inputs a render reads. */
class InsightRenderReadsSpec extends InsightRenderServiceSpecBase {

  "InsightRendered and latestFor" should {

    // 4.11
    "publish one event for the ok render only, and latestFor returns the newest ok" in {
      val fx = seedFx()
      val model = new FakeInsightModel
      val svc = newService(model)
      val seen = new CopyOnWriteArrayList[InsightRendered]()
      svc.addListener(e => seen.add(e))
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("ok row")(rowsOf(fx.insight).nonEmpty)
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual)) // unchanged: skipped, no event
      until("skip row")(rowsOf(fx.insight).size == 2)
      seen.asScala.toVector.map(_.outputId) shouldBe Vector(fx.insight.value)
      val ok = rowsOf(fx.insight).head
      seen.get(0).recordId shouldBe ok.id
      awaitDb(svc.latestFor(fx.insight.value)).map(_.id) shouldBe Some(ok.id)
    }
  }

  "manual refresh" should {

    "refuse a viewer, hide a stranger, and report started=false while a render is in flight" in {
      val fx = seedFx()
      val viewer = seedUser("beta"); val stranger = seedUser("beta")
      grantPipeline(fx.pid.value, viewer, "viewer")
      val model = new FakeInsightModel
      val (p, hang) = hanging()
      model.behaviour = hang
      val svc = newService(model)
      awaitDb(svc.refresh(fx.insight, AuthenticatedUser(UserId(viewer)), InsightTrigger.Manual)) shouldBe a[Left[_, _]]
      awaitDb(svc.refresh(fx.insight, AuthenticatedUser(UserId(viewer)), InsightTrigger.Manual)).left.toOption.get shouldBe a[ServiceError.Forbidden]
      awaitDb(svc.refresh(fx.insight, AuthenticatedUser(UserId(stranger)), InsightTrigger.Manual)).left.toOption.get shouldBe a[ServiceError.NotFound]
      awaitDb(svc.refresh(fx.metric, asOwner(fx), InsightTrigger.Manual)).left.toOption.get shouldBe a[ServiceError.NotFound]
      model.sends shouldBe 0
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Pin)) shouldBe Right(InsightRefreshAccepted(fx.insight.value, started = true))
      until("in flight")(model.sends == 1)
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual)) shouldBe Right(InsightRefreshAccepted(fx.insight.value, started = false))
      p.success(Right(InsightModelResponse("Done.", FakeInsightModel.Usage, ClaudeModelCatalog.HaikuId)))
      until("pin row")(rowsOf(fx.insight).nonEmpty)
      rowsOf(fx.insight).head.trigger shouldBe InsightTrigger.Pin
    }
  }

  "the inputs a render reads" should {

    // 4.14
    def builder = new InsightInputsBuilder(outputRepo, stepRepo, snapshotRepo, historyService)
    def inputsFor(fx: Fx, cfgJson: String) = {
      val insight  = awaitDb(outputRepo.findByIdInternal(fx.insight)).get
      val pipeline = awaitDb(pipelineRepo.findByIdInternal(fx.pid)).get
      val cfg      = InsightConfig.parse(JsonParser(cfgJson).asJsObject, _ => true).toOption.get
      awaitDb(builder.build(insight, cfg, pipeline, Instant.now(), InsightLimits()))
    }

    "infer delta from a metric-with-compare sibling, and read the node's siblings when reads.outputs is absent" in {
      val fx = seedFx()
      val (_, trigger, runs, _) = wired()
      realRun(runs, fx); realRun(runs, fx)
      val built = inputsFor(fx, "{}")
      built.preset shouldBe InsightPreset.Delta
      built.inputs.compares.map(_.outputId) shouldBe Vector(fx.metric.value)
      built.inputs.head should not be empty
    }

    "skip a dangling id and the insight itself in reads.outputs" in {
      val fx = seedFx()
      realRun(runsWith(InsightRunTrigger.NoOp), fx)
      val built = inputsFor(fx, s"""{"reads":{"outputs":["gone","${fx.insight.value}"]}}""")
      built.inputs.compares shouldBe empty
    }

    "read an Output on another node when reads.outputs names it, yet leave the preset to the insight's own node" in {
      val fx = seedFx(withInsight = false) // the metric-with-compare Output lives on the first step
      val noop = runsWith(InsightRunTrigger.NoOp)
      realRun(noop, fx); realRun(noop, fx) // two history points, so the metric has a previous_run compare
      val child = awaitDb(stepRepo.insertInternal(fx.pid, "assert", AssertConfig(Vector.empty), enabled = true, Some(fx.stepId), explicitRootId = None))
      val insight = awaitDb(outputRepo.insertInternal(fx.pid, Some(child.id), UserId(fx.owner), "far insight", OutputKind.Insight, JsObject.empty, explicitRootId = None, actor = AuthenticatedUser(UserId(fx.owner))))
      val built = inputsFor(fx.copy(insight = insight.id), s"""{"reads":{"outputs":["${fx.metric.value}"]}}""")
      built.inputs.compares.map(_.outputId) shouldBe Vector(fx.metric.value) // read from another node...
      built.preset shouldBe InsightPreset.Summary                            // ...but its compare is not on the insight's node
    }

    "ignore a disabled step's op when inferring the preset" in {
      def preset(limitEnabled: Boolean): InsightPreset = {
        val fx   = seedFx(withInsight = false)
        val sort = awaitDb(stepRepo.insertInternal(fx.pid, "sort", SortConfig(Vector(SortKey("amount", "desc"))), enabled = true, Some(fx.stepId), explicitRootId = None))
        val lim  = awaitDb(stepRepo.insertInternal(fx.pid, "limit", LimitConfig(1), enabled = limitEnabled, Some(sort.id), explicitRootId = None))
        awaitDb(outputRepo.insertInternal(fx.pid, Some(lim.id), UserId(fx.owner), "top", OutputKind.Table, JsObject.empty, explicitRootId = None, actor = AuthenticatedUser(UserId(fx.owner))))
        val insight = awaitDb(outputRepo.insertInternal(fx.pid, Some(lim.id), UserId(fx.owner), "top insight", OutputKind.Insight, JsObject.empty, explicitRootId = None, actor = AuthenticatedUser(UserId(fx.owner))))
        inputsFor(fx.copy(insight = insight.id), "{}").preset
      }
      preset(limitEnabled = true) shouldBe InsightPreset.Leaders  // sort then limit under a table: the TopN shape
      preset(limitEnabled = false) shouldBe InsightPreset.Summary // the disabled limit no longer counts
    }
  }
}
