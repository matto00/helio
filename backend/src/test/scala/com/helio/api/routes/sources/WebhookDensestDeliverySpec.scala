package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.{WebhookIngestSettings, WebhookShapes}
import com.helio.testsupport.WebhookIngestFixture

/** HEL-604: the delivery with the largest reservation per byte fits pools of the production sizes on its own, so it is stored rather than
 *  answered busy for ever. The pools are its own, so nothing else in the JVM holds any of them. */
class WebhookDensestDeliverySpec extends WebhookIngestFixture {

  private val body  = new WeightedReadPool(SourceReadLimits.DefaultReadBodyPoolBytes)
  private val parse = new WeightedReadPool(SourceReadLimits.DefaultReadPoolBytes)

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    readPools = new DefaultReadPools(body, parse, new PrincipalSlots(), budgetBytes = SourceReadLimits.DefaultReadBudgetBytes)
  ))

  "the densest 2 MiB delivery" should {
    "be stored through pools of the production sizes, and release all it held" in {
      val (id, token) = newHook()
      val reply       = post(id, token, WebhookShapes.densest.utf8String)
      withClue(reply.body)(reply.status shouldBe 200)
      body.inUse shouldBe 0L
      parse.inUse shouldBe 0L
    }
  }
}
