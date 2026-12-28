package com.helio.api.routes.pipelines

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRootId, PipelineStepId}
import com.helio.testsupport.BilledReadsFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods.{GET, PATCH, POST}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2288: who gets which answer, and which nodes beside a billed source are still previewed. */
class BilledSourceRefusalSpec extends AnyWordSpec with Matchers with BilledReadsFixture {

  private def obj(fields: (String, JsValue)*): JsObject = JsObject(fields: _*)
  private def str(s: String): JsString                  = JsString(s)
  private val Limit: (String, JsValue)                  = "type" -> str("limit")
  private val LimitConfig: (String, JsValue)            = "config" -> obj("count" -> JsNumber(100))

  private final case class Built(id: String, rootIds: Vector[String])

  private def pipeline(sourceIds: String*): Built = {
    val created = sendOk(POST, "/api/pipelines", Some(obj("name" -> str("p"), "roots" -> JsArray(sourceIds.map(s => obj("sourceId" -> str(s))).toVector))))
    val roots   = created.asJsObject.fields("roots").asInstanceOf[JsArray].elements.map(e => idOf(e))
    Built(idOf(created), roots)
  }

  private def limitStep(p: Built, extra: (String, JsValue)*): String =
    idOf(sendOk(POST, s"/api/pipelines/${p.id}/steps", Some(obj((Seq(Limit, LimitConfig) ++ extra): _*))))

  private def joinStep(p: Built, secondary: JsObject, extra: (String, JsValue)*): String = {
    val config = obj("secondaryInput" -> secondary, "joinKey" -> str("name"), "joinType" -> str("inner"))
    idOf(sendOk(POST, s"/api/pipelines/${p.id}/steps", Some(obj((Seq("type" -> str("join"), "config" -> config) ++ extra): _*))))
  }

  private def sourceInput(id: String) = obj("kind" -> str("source"), "dataSourceId" -> str(id))

  private def output(p: Built, node: (String, JsValue)): String = {
    val id = idOf(sendOk(POST, s"/api/pipelines/${p.id}/outputs", Some(obj(node, "kind" -> str("table"), "name" -> str("o")))))
    awaitBackfill(id)
    id
  }

  /** `(status, body)` of a step preview, with the reads it cost left in `billedReads`. */
  private def preview(p: Built, stepId: String, as: AuthenticatedUser = owner): (Int, JsObject) = {
    resetReads()
    val (status, body) = send(GET, s"/api/pipelines/${p.id}/steps/$stepId/preview", as = as)
    status -> body.parseJson.asJsObject
  }

  private def shared(p: Built): Built = { grant(p.id, viewer, "viewer"); grant(p.id, editor, "editor"); p }

  "a preview of a billed node" should {
    lazy val bq   = bigQuerySource("events")
    lazy val p    = shared(pipeline(bq))
    lazy val step = limitStep(p)
    lazy val out  = output(p, "nodeStepId" -> str(step))

    def requests = Seq(
      GET  -> s"/api/pipelines/${p.id}/steps/$step/preview",
      POST -> s"/api/pipelines/${p.id}/preview",
      POST -> s"/api/pipelines/${p.id}/preview?outputId=$out"
    )

    "answer a stranger 404, as for any pipeline, and read nothing" in {
      requests.foreach { case (method, uri) =>
        resetReads()
        withClue(uri)(send(method, uri, as = stranger)._1 shouldBe 404)
        seenList shouldBe empty
      }
    }

    "answer its owner, an editor and a viewer 409 and read nothing" in {
      for (user <- Seq(owner, editor, viewer); (method, uri) <- requests) {
        resetReads()
        val (status, body) = send(method, uri, as = user)
        withClue(s"$uri $body: ")(status shouldBe 409)
        seenList shouldBe empty
      }
    }

    "answer a sample request by the access rules first, then by whether a load was asked for" in {
      val sample = s"/api/data-sources/$bq/sample?pipelineId=${p.id}"
      resetReads()
      send(GET, s"$sample&load=true", as = stranger)._1 shouldBe 404
      send(GET, sample, as = stranger)._1 shouldBe 404
      send(GET, sample, as = viewer)._1 shouldBe 404
      send(GET, sample, as = editor)._1 shouldBe 409
      send(GET, s"$sample&load=false", as = owner)._1 shouldBe 409
      seenList shouldBe empty
      send(GET, s"$sample&load=true", as = editor)._1 shouldBe 200
      billedReads shouldBe 1
    }

    "say for all Outputs at once that one Output can still be previewed" in {
      val (_, body) = send(POST, s"/api/pipelines/${p.id}/preview")
      body should include("Or preview one Output that does not use it.")
      send(POST, s"/api/pipelines/${p.id}/preview?outputId=$out")._2 should not include "Or preview one Output"
    }
  }

  "a node beside a billed root" should {
    lazy val bq    = bigQuerySource("billed")
    lazy val free  = datasetSource("free")
    lazy val p     = shared(pipeline(bq, free))
    lazy val onBq   = limitStep(p, "rootId" -> str(p.rootIds(0)))
    lazy val onFree = limitStep(p, "rootId" -> str(p.rootIds(1)))

    "be previewed for the owner and a viewer without reading the billed root" in {
      onBq
      for (user <- Seq(owner, viewer)) {
        val (status, body) = preview(p, onFree, user)
        withClue(body.compactPrint)(status shouldBe 200)
        body.fields("rows").asInstanceOf[JsArray].elements should not be empty
        seenList shouldBe empty
      }
      preview(p, onBq)._1 shouldBe 409
    }

    "be told apart by root for Outputs bound to the roots themselves" in {
      val freeOut = output(p, "rootId" -> str(p.rootIds(1)))
      val bqOut   = output(p, "rootId" -> str(p.rootIds(0)))
      resetReads()
      send(POST, s"/api/pipelines/${p.id}/preview?outputId=$freeOut")._1 shouldBe 200
      send(POST, s"/api/pipelines/${p.id}/preview?outputId=$bqOut")._1 shouldBe 409
      seenList shouldBe empty
    }

    "be refused when its lane crosses into the billed root, and when a disabled rejoin does" in {
      val union = obj("secondaryInput" -> obj("kind" -> str("lane"), "stepId" -> str(onBq)))
      val rejoin = idOf(sendOk(POST, s"/api/pipelines/${p.id}/steps",
        Some(obj("type" -> str("union"), "config" -> union, "parentStepId" -> str(onFree)))))
      preview(p, rejoin)._1 shouldBe 409
      seenList shouldBe empty
      val after = limitStep(p, "parentStepId" -> str(rejoin))
      sendOk(PATCH, s"/api/pipeline-steps/$rejoin", Some(obj("enabled" -> JsFalse)))
      preview(p, after)._1 shouldBe 409
      seenList shouldBe empty
    }

    "be previewed when the other root is an image" in {
      val image = newImageSource()
      val mixed = pipeline(bq, image)
      val onImage = limitStep(mixed, "rootId" -> str(mixed.rootIds(1)))
      preview(mixed, onImage)._1 shouldBe 200
      seenList shouldBe empty
    }

    "name the first root it did read in the truncation notice" in {
      val capped = restSource("capped-rest", rowCap = Some(1))
      val mixed  = pipeline(bq, capped)
      val (status, body) = preview(mixed, limitStep(mixed, "rootId" -> str(mixed.rootIds(1))))
      status shouldBe 200
      body.fields("truncationNotice").convertTo[String] should include("capped-rest")
      body.fields("truncationNotice").convertTo[String] should not include "billed"
    }
  }

  "a billed source joined in" should {
    "refuse the join while it is enabled and preview past it once disabled" in {
      val bq   = bigQuerySource("joined")
      val p    = pipeline(datasetSource("names"))
      val join = joinStep(p, sourceInput(bq))
      val next = limitStep(p)
      preview(p, next)._1 shouldBe 409
      seenList shouldBe empty
      sendOk(PATCH, s"/api/pipeline-steps/$join", Some(obj("enabled" -> JsFalse)))
      preview(p, next)._1 shouldBe 200
      seenList shouldBe empty
    }
  }

  "the pipeline and source payloads" should {
    lazy val bq   = bigQuerySource("named")
    lazy val p    = pipeline(datasetSource("rows"))
    lazy val join = joinStep(p, sourceInput(bq))

    def billedIds(body: JsValue): Option[JsValue] = body.asJsObject.fields.get("billedSourceIds")

    "name the billed sources on the single read, with and without the definition, and on a rename" in {
      join
      val expected = Some(JsArray(str(bq)))
      billedIds(sendOk(GET, s"/api/pipelines/${p.id}")) shouldBe expected
      billedIds(sendOk(GET, s"/api/pipelines/${p.id}?definition=true")) shouldBe expected
      billedIds(sendOk(PATCH, s"/api/pipelines/${p.id}", Some(obj("name" -> str("renamed"))))) shouldBe expected
      sendOk(PATCH, s"/api/pipeline-steps/$join", Some(obj("enabled" -> JsFalse)))
      billedIds(sendOk(GET, s"/api/pipelines/${p.id}")) shouldBe expected
    }

    "omit them for a pipeline without one" in {
      billedIds(sendOk(GET, s"/api/pipelines/${pipeline(datasetSource("plain")).id}")) shouldBe None
    }

    // The rename answer: the single read of such a pipeline already fails on its fingerprint, which reads every step.
    "fall back to the roots when a stored step config cannot be read" in {
      val broken = pipeline(bq)
      val stepId = limitStep(broken)
      await(db.run(sqlu"""UPDATE pipeline_steps SET op = 'join', config = '{"rightDataSourceId":"x"}' WHERE id = $stepId"""))
      billedIds(sendOk(PATCH, s"/api/pipelines/${broken.id}", Some(obj("name" -> str("still-renamable"))))) shouldBe Some(JsArray(str(bq)))
    }

    "mark only the billed source in the source list" in {
      snowflakeSource("marked")
      val items = sendOk(GET, "/api/data-sources").asJsObject.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)
      val marks = items.map(i => i.fields("type").convertTo[String] -> i.fields.get("billedPerRead")).toMap
      marks("bigquery") shouldBe Some(JsTrue)
      marks("snowflake") shouldBe Some(JsTrue)
      marks("dataset") shouldBe None
    }
  }

  "every way into the backfill" should {
    "skip a billed node, and fill a free node beside a billed root without reading it" in {
      val bq   = bigQuerySource("backfill")
      val p    = pipeline(bq, datasetSource("side"))
      val onBq = limitStep(p, "rootId" -> str(p.rootIds(0)))
      val free = limitStep(p, "rootId" -> str(p.rootIds(1)))
      sendOk(POST, s"/api/pipelines/${p.id}/run")
      // Counted from before the creates: a create that read would also fill the node, and hide every later way in.
      resetReads()
      val onBqOut = output(p, "nodeStepId" -> str(onBq))
      val rootOut = output(p, "rootId" -> str(p.rootIds(0)))
      sendOk(PATCH, s"/api/outputs/$onBqOut", Some(obj("name" -> str("edited"))))
      sendOk(PATCH, s"/api/outputs/$rootOut", Some(obj("name" -> str("edited"))))
      awaitBackfill(onBqOut)
      awaitBackfill(rootOut)
      await(runService.backfillOutputNode(PipelineId(p.id), Some(PipelineStepId(onBq)), owner, None))
      await(runService.backfillOutputNode(PipelineId(p.id), None, owner, Some(PipelineRootId(p.rootIds(0)))))
      await(runService.backfillOutputNode(PipelineId(p.id), None, owner, None))
      seenList shouldBe empty

      val freeOut = output(p, "nodeStepId" -> str(free))
      seenList shouldBe empty
      sendOk(GET, s"/api/outputs/$freeOut/rows").asJsObject.fields("items").asInstanceOf[JsArray].elements should not be empty
    }
  }
}
