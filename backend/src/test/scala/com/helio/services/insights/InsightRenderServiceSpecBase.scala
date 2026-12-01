package com.helio.services.insights

import spray.json.{JsArray, JsNumber, JsObject, JsString, JsonParser}
import com.helio.domain.insights._
import com.helio.testsupport._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import java.time.Duration
import scala.concurrent.ExecutionContext

/** HEL-1743: shared setup of the insight render service specs (embedded-postgres harness, clock reset, `wired`, `amountsRead`). */
trait InsightRenderServiceSpecBase extends AnyWordSpec with Matchers with BeforeAndAfterAll with BeforeAndAfterEach with InsightRenderFixture {

  protected implicit val ec: ExecutionContext = ExecutionContext.global
  override protected def harnessEc: ExecutionContext = ec

  override def beforeAll(): Unit = { startHarness(); assertAppPoolEnforcesRls() }
  override def afterAll(): Unit  = stopHarness()
  override def beforeEach(): Unit = shiftedClock.offset = Duration.ZERO // render stamps must stay comparable to last_run_at

  protected val hour = Duration.ofHours(1)

  /** A service and the trigger a real run calls; `model` is the fake the service sends through. */
  protected def wired(model: FakeInsightModel = new FakeInsightModel, svcFactory: FakeInsightModel => InsightRenderService = null) = {
    val svc     = if (svcFactory == null) newService(model) else svcFactory(model)
    val trigger = new RecordingTrigger(svc)
    (svc, trigger, runsWith(trigger), model)
  }

  /** HEL-1918: the numeric `amount` cell values the render read, parsed from the JSON between the prompt's data tags. Asserting on
   *  these (never a digit string in the whole prompt) keeps random Output ids and timestamps out of the check. Fails loudly when the tags
   *  or the citations are missing, so a prompt-format change cannot yield a silently empty set. */
  protected def amountsRead(prompt: String): Set[Double] = {
    val open  = prompt.indexOf(InsightPrompts.OpenTag)
    val close = prompt.indexOf(InsightPrompts.CloseTag)
    if (open < 0 || close < open) fail(s"prompt has no ${InsightPrompts.OpenTag}...${InsightPrompts.CloseTag} block")
    val json = JsonParser(prompt.substring(open + InsightPrompts.OpenTag.length, close).trim).asJsObject
    json.fields.get("citations") match {
      case Some(JsArray(citations)) =>
        citations.collect {
          case c: JsObject if c.fields.get("field").contains(JsString("amount")) =>
            c.fields.get("value") match {
              case Some(JsNumber(n)) => n.toDouble
              case other             => fail(s"amount citation has a non-numeric value: $other")
            }
        }.toSet
      case other => fail(s"insight data has no citations array: $other")
    }
  }
}
