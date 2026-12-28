package com.helio.api.routes.pipelines

import com.helio.domain.connectors.ConnectorRegistry
import com.helio.domain.engine.PipelineCostEstimator
import com.helio.domain.engine.PipelineCostEstimator.{CostInput, RootCost, StepInput}
import com.helio.testsupport.BilledReadsFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods.{GET, POST}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2288: nobody asks for an automatic run, so none reads a billed source. */
class BilledSourceAutoRunSpec extends AnyWordSpec with Matchers with BilledReadsFixture {

  private def obj(fields: (String, JsValue)*): JsObject = JsObject(fields: _*)
  private def str(s: String): JsString                  = JsString(s)

  private val billedKinds = ConnectorRegistry.all.filter(_.billedPerRead).map(_.kind)

  /** A pipeline rooted at `rootSourceId` with a join to `secondaryId`, after one run the user asked for. */
  private def joined(rootSourceId: String, secondaryId: String): String = {
    val pipelineId = idOf(sendOk(POST, "/api/pipelines", Some(obj("name" -> str("p"), "roots" -> JsArray(obj("sourceId" -> str(rootSourceId)))))))
    val config = obj("secondaryInput" -> obj("kind" -> str("source"), "dataSourceId" -> str(secondaryId)), "joinKey" -> str("name"), "joinType" -> str("inner"))
    sendOk(POST, s"/api/pipelines/$pipelineId/steps", Some(obj("type" -> str("join"), "config" -> config)))
    sendOk(POST, s"/api/pipelines/$pipelineId/run")
    pipelineId
  }

  private def write(datasetId: String): Unit = {
    sendOk(POST, s"/api/data-sources/$datasetId/rows", Some(obj("rows" -> JsArray(JsArray(str("bob"))))))
    ()
  }

  "the cost verdict" should {
    "deny every billed kind, as a root and as a joined source" in {
      billedKinds should not be empty
      for (kind <- billedKinds) {
        val asRoot = PipelineCostEstimator.estimate(CostInput(Vector.empty, Vector(RootCost("r", Some(kind), hasSourceUrl = false, None)), Some(1L)))
        withClue(s"$kind as a root: ")(asRoot.autoRunnable shouldBe false)
        val dataset = RootCost("r", Some("dataset"), hasSourceUrl = false, Some(1L))
        val asJoin  = PipelineCostEstimator.estimate(CostInput(Vector(StepInput("s", "join", readsBilledSource = true)), Vector(dataset), Some(1L)))
        asJoin.reasons.map(r => r.code -> r.stepId) shouldBe Vector("remote-fetch" -> Some("s"))
      }
    }
  }

  "a pipeline that joins a billed source" should {
    "be reported not auto-runnable by analyze, naming the step and not the source" in {
      val bq       = bigQuerySource("secret-lookup")
      val pipeline = joined(datasetSource("names"), bq)
      val analysis = sendOk(GET, s"/api/pipelines/$pipeline/analyze").asJsObject.fields("costVerdict").asJsObject
      analysis.fields("autoRunnable") shouldBe JsFalse
      val reasons = analysis.fields("reasons").compactPrint
      reasons should include("remote-fetch")
      reasons should not include "secret-lookup"
      reasons should not include bq
    }

    "not be run by a webhook delivery to its root, where a free join is" in {
      for (kind <- billedKinds) withClue(s"$kind: ") {
        val (paidHook, freeHook) = (storedSource("paid-hook", "webhook", "{}"), storedSource("free-hook", "webhook", "{}"))
        Seq(paidHook, freeHook).foreach(deliverWebhook)
        val paid = joined(paidHook, billedSource(kind, s"hooked-lookup-$kind"))
        val free = joined(freeHook, datasetSource(s"hooked-free-$kind"))
        val (paidRuns, freeRuns) = (runCount(paid), runCount(free))
        resetReads()
        Seq(paidHook, freeHook).foreach(deliverWebhook)
        pendingAutoRun(paid) shouldBe false
        pendingAutoRun(free) shouldBe true
        fireAutoRuns(free) shouldBe freeRuns + 1
        runCount(paid) shouldBe paidRuns
        billedRequests shouldBe 0
      }
    }

    "be left alone when the dataset is written, and a free join still runs" in {
      for (kind <- billedKinds) withClue(s"$kind: ") {
        val names = datasetSource(s"written-$kind")
        val freed = joined(names, datasetSource(s"free-lookup-$kind"))
        val paid  = joined(names, billedSource(kind, s"paid-lookup-$kind"))
        val (freeRuns, paidRuns) = (runCount(freed), runCount(paid))
        resetReads()
        write(names)
        pendingAutoRun(paid) shouldBe false
        fireAutoRuns(freed) shouldBe freeRuns + 1
        runCount(paid) shouldBe paidRuns
        billedRequests shouldBe 0
      }
    }
  }
}
