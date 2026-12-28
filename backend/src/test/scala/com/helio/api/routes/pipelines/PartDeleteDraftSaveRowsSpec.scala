package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.testsupport.{DatasetRowsTestSupport, DraftSaveApiFixture, DraftSaveSeed}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCode, StatusCodes}
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-2272: what a draft save, and the Undo of it, do to saved rows. The full route tree over the non-BYPASSRLS app pool.
 *
 *  Of the seed: `oa` and `ob` are on step t2, `oc` alone on step t3, `od` alone on root r2. */
class PartDeleteDraftSaveRowsSpec extends DraftSaveApiFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository =
    new PipelineRunRepository(ctx)(ec)

  private def saveRows(seed: DraftSaveSeed, stepId: Option[String], rootId: Option[String]): Unit = {
    val step = stepId.fold("NULL")(s => s"'$s'")
    val root = rootId.fold("NULL")(r => s"'$r'")
    exec(s"""INSERT INTO node_snapshots (pipeline_id, node_step_id, root_id, row_index, data) VALUES
            |('${seed.pipeline}', $step, $root, 0, '{"n":1}'), ('${seed.pipeline}', $step, $root, 1, '{"n":2}')""".stripMargin)
  }

  /** A seed with two saved rows under t2, t3, t4 (which has no Output: an old leftover) and r2, and no panel or alert rule. */
  private def seedWithRows(): DraftSaveSeed = {
    val seed = seedPipeline()
    exec(s"DELETE FROM panels WHERE id IN ('${seed.pa}','${seed.pb}')")
    exec(s"DELETE FROM alert_rules WHERE id IN ('${seed.ra}','${seed.rb}')")
    Seq(seed.t2, seed.t3, seed.t4).foreach(s => saveRows(seed, Some(s), None))
    saveRows(seed, None, Some(seed.r2))
    seed
  }

  /** Saved rows per node: (t2, t3, t4, r2). */
  private def nodes(seed: DraftSaveSeed): (Int, Int, Int, Int) = {
    def count(where: String) = queryStrings(s"SELECT count(*) FROM node_snapshots WHERE pipeline_id='${seed.pipeline}' AND $where").head.toInt
    (count(s"node_step_id='${seed.t2}'"), count(s"node_step_id='${seed.t3}'"), count(s"node_step_id='${seed.t4}'"),
      count(s"root_id='${seed.r2}' AND node_step_id IS NULL"))
  }

  private def savedOk(seed: DraftSaveSeed, draft: JsObject): String = {
    val (code, body) = save(seed, userA, draft)
    withClue(body.compactPrint)(code shouldBe StatusCodes.OK)
    body.fields("saved").asJsObject.fields("applicationId").convertTo[String]
  }

  private def undoOk(applicationId: String): Unit =
    req(HttpMethods.POST, s"/api/patch-sets/$applicationId/undo", userA) ~> routes ~> check {
      withClue(responseAs[String])(status shouldBe StatusCodes.OK)
    }

  private def outputRowsOf(outputId: String): (Int, Boolean) = {
    val (code, body): (StatusCode, JsObject) = get(s"/api/outputs/$outputId/rows", userA)
    withClue(body.compactPrint)(code shouldBe StatusCodes.OK)
    (body.fields("items").convertTo[Vector[JsValue]].size, body.fields("materialized").convertTo[Boolean])
  }

  private def newOutput(clientId: String, nodeKey: (String, String)): JsObject =
    JsObject("clientId" -> JsString(clientId), "name" -> JsString(clientId), "kind" -> JsString("table"), nodeKey._1 -> JsString(nodeKey._2),
      "config" -> JsObject.empty)

  "a draft save" should {
    "leave no saved row of a step it removes, and keep the other nodes' rows" in {
      val seed = seedWithRows()
      val (fp, definition) = read(seed)
      val draft = draftOf(fp, definition)
      savedOk(seed, withConfirm(withOutputs(withSteps(draft, without(stepsOf(draft), seed.t3)), without(outputsOf(draft), seed.oc)),
        confirm(steps = Seq(seed.t3), outputs = Seq(seed.oc))))
      withClue("rows of (t2, t3, t4, r2): ")(nodes(seed) shouldBe ((2, 0, 2, 2)))
    }

    "leave no saved row of a node whose only Output it removes, step-bound and root-bound" in {
      val seed = seedWithRows()
      val (fp, definition) = read(seed)
      val draft = draftOf(fp, definition)
      savedOk(seed, withConfirm(withOutputs(draft, without(outputsOf(draft), seed.oc, seed.od)), confirm(outputs = Seq(seed.oc, seed.od))))
      withClue("rows of (t2, t3, t4, r2): ")(nodes(seed) shouldBe ((2, 0, 2, 0)))
    }

    "keep a node's rows while another Output stays on it" in {
      val seed = seedWithRows()
      val (fp, definition) = read(seed)
      val draft = draftOf(fp, definition)
      savedOk(seed, withConfirm(withOutputs(draft, without(outputsOf(draft), seed.oa)), confirm(outputs = Seq(seed.oa))))
      nodes(seed) shouldBe ((2, 2, 2, 2))
    }

    "keep the rows of a node whose only Output it replaces, for the new Output and for the Output an Undo restores" in {
      val seed = seedWithRows()
      val (fp, definition) = read(seed)
      val draft   = draftOf(fp, definition)
      val outputs = without(outputsOf(draft), seed.oc, seed.od) :+ newOutput("new-step", "nodeStepId" -> seed.t3) :+ newOutput("new-root", "rootId" -> seed.r2)
      val appId   = savedOk(seed, withConfirm(withOutputs(draft, outputs), confirm(outputs = Seq(seed.oc, seed.od))))
      nodes(seed) shouldBe ((2, 2, 2, 2))
      val created = queryStrings(s"SELECT id FROM outputs WHERE pipeline_id='${seed.pipeline}' AND name IN ('new-step','new-root')")
      created.size shouldBe 2
      created.foreach(id => outputRowsOf(id) shouldBe ((2, true)))

      undoOk(appId)
      nodes(seed) shouldBe ((2, 2, 2, 2))
      outputRowsOf(seed.oc) shouldBe ((2, true))
      outputRowsOf(seed.od) shouldBe ((2, true))
    }
  }

  "an Undo of a draft save that removed an Output with rows" should {
    "restore the Output with no rows and materialized false, until the next run fills it" in {
      val seed = seedWithRows()
      await(superDb.run(DatasetRowsTestSupport.seedActionsFromRaw(seed.ds1, """{"columns":[{"name":"name","type":"string"}],"rows":[["alice"],["bob"]]}""")))
      await(superDb.run(DatasetRowsTestSupport.seedActionsFromRaw(seed.ds2, """{"columns":[{"name":"name","type":"string"}],"rows":[["carol"]]}""")))
      val (fp, definition) = read(seed)
      val draft = draftOf(fp, definition)
      val appId = savedOk(seed, withConfirm(withOutputs(draft, without(outputsOf(draft), seed.oc)), confirm(outputs = Seq(seed.oc))))
      undoOk(appId)
      withClue("(items, materialized) after the Undo: ")(outputRowsOf(seed.oc) shouldBe ((0, false)))

      req(HttpMethods.POST, s"/api/pipelines/${seed.pipeline}/run", userA) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
      val (items, materialized) = outputRowsOf(seed.oc)
      materialized shouldBe true
      items should be > 0
    }
  }
}
