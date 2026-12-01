package com.helio.services.insights

import com.helio.domain.insights._
import com.helio.domain.model._
import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.testsupport._
import scala.concurrent.Future

/** HEL-1743: weighted owner-charged quota and model resolution. */
class InsightRenderQuotaModelSpec extends InsightRenderServiceSpecBase {

  "weighted, owner-charged quota" should {

    // 4.6
    for ((id, weight) <- Seq(ClaudeModelCatalog.HaikuId -> 1, ClaudeModelCatalog.SonnetId -> 4, ClaudeModelCatalog.OpusId -> 8))
      s"charge a beta owner $weight for $id, once, and request that model" in {
        val fx = seedFx(insightConfig = s"""{"model":"$id"}""")
        val (svc, _, _, model) = wired()
        awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
        until("ok row")(rowsOf(fx.insight).nonEmpty)
        counterOf(fx.owner) shouldBe weight
        model.requests.head.model shouldBe Some(id)
        rowsOf(fx.insight).head.model shouldBe Some(id)
      }

    "honour an env weight override, charge the validator retry only once, and never count an owner-tier owner" in {
      val catalog = ClaudeModelCatalog.fromEnv(Map("HELIO_BETA_MODEL_WEIGHTS" -> "claude-sonnet-5-5=6"))
      val fx      = seedFx(insightConfig = """{"model":"claude-sonnet-5-5"}""")
      val m1      = new FakeInsightModel
      var n       = 0
      m1.behaviour = r => { n += 1; Future.successful(Right(InsightModelResponse(if (n == 1) "Revenue is 999." else "Revenue held steady.", FakeInsightModel.Usage, r.model.get))) }
      val svc = newService(m1, catalog = catalog)
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("ok row")(rowsOf(fx.insight).nonEmpty)
      m1.sends shouldBe 2
      counterOf(fx.owner) shouldBe 6
      val ownerFx = seedFx(tier = "owner", insightConfig = """{"model":"claude-opus-5-5"}""")
      awaitDb(svc.refresh(ownerFx.insight, asOwner(ownerFx), InsightTrigger.Manual))
      until("owner row")(rowsOf(ownerFx.insight).nonEmpty)
      counterOf(ownerFx.owner) shouldBe 0
    }

    "charge the pipeline owner, never the editor who triggered it" in {
      val fx     = seedFx()
      val editor = seedUser("beta")
      grantPipeline(fx.pid.value, editor, "editor")
      val (svc, _, _, _) = wired()
      awaitDb(svc.refresh(fx.insight, AuthenticatedUser(UserId(editor)), InsightTrigger.Manual)) shouldBe a[Right[_, _]]
      until("ok row")(rowsOf(fx.insight).nonEmpty)
      counterOf(fx.owner) shouldBe 1
      counterOf(editor) shouldBe 0
    }
  }

  "model resolution" should {

    // 4.7
    "use the server default, with weight 1, when it is not a catalog model and the insight has no model" in {
      val fx = seedFx()
      val model = new FakeInsightModel
      val svc = newService(model, serverDefault = "claude-opus-4-8")
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("ok row")(rowsOf(fx.insight).nonEmpty)
      model.requests.head.model shouldBe None
      counterOf(fx.owner) shouldBe 1
      rowsOf(fx.insight).head.model shouldBe Some("claude-opus-4-8")
    }

    "record a failed, no-model row and charge nothing for a stored model that is no longer selectable" in {
      val fx = seedFx(insightConfig = """{"model":"claude-opus-5-5"}""")
      val narrowed = ClaudeModelCatalog.fromEnv(Map("CLAUDE_SELECTABLE_MODELS" -> "claude-haiku-5-5"))
      val model = new FakeInsightModel
      val svc = newService(model, catalog = narrowed)
      for (_ <- 1 to 2) {
        awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
        Thread.sleep(300)
      }
      model.sends shouldBe 0
      counterOf(fx.owner) shouldBe 0
      val rows = rowsOf(fx.insight)
      rows should have size 1
      rows.head.status shouldBe InsightStatus.Failed
      rows.head.model shouldBe None
    }

    "record a no-model failed row and charge nobody when no model is configured" in {
      val fx = seedFx()
      val model = new FakeInsightModel
      val svc = newService(model, available = false)
      awaitDb(svc.refresh(fx.insight, asOwner(fx), InsightTrigger.Manual))
      until("failed row")(rowsOf(fx.insight).nonEmpty)
      model.sends shouldBe 0
      counterOf(fx.owner) shouldBe 0
      rowsOf(fx.insight).head.model shouldBe None
    }
  }
}
