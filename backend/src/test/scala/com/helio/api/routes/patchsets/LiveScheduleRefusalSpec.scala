package com.helio.api.routes.patchsets

import com.helio.api.protocols.pipelines._
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository
import com.helio.services.ServiceError
import com.helio.services.patchsets.PatchSetUndoService
import com.helio.services.pipelines.draft.DraftRestore
import com.helio.testsupport.{DraftSaveHarness, LiveScheduleSeeds}
import org.apache.pekko.http.scaladsl.model.{StatusCode, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2258 D9: while a pipeline has a live schedule, every write path refuses what it would add that a live pipeline may
 *  not contain, and leaves the definition as it was. */
class LiveScheduleRefusalSpec extends PatchSetRoutesFixture {

  private lazy val seeds = new LiveScheduleSeeds(db)
  private lazy val drafts = new DraftSaveHarness(new DbContext(db, db)(routeEc))
  private lazy val undoService = new PatchSetUndoService(
    panelService, dashboardService, dataSourceService, pipelineService, panelRepo, dashboardRepo, dataSourceRepo,
    pipelineRepo, pipelineStepRepo, new PatchSetApplicationRepository(drafts.ctx), outputRepo,
    draftRestore = new DraftRestore(drafts.service, drafts.outputRepo, drafts.panelRepo, drafts.dashboardRepo)
  )

  private def makeLive(pid: PipelineId): Unit = {
    exec(sqlu"UPDATE users SET tier = 'owner' WHERE id = $userAId::uuid")
    // The cases share one user, whose tier allows 10 live schedules: free the places of the earlier cases.
    exec(sqlu"UPDATE pipeline_schedules SET enabled = false")
    await(scheduleService.put(pid, PutPipelineScheduleRequest("interval", "10s", None, "UTC"), userA)).isRight shouldBe true
    ()
  }

  private def livePipeline(): PipelineId = {
    val pid = newPipeline()
    makeLive(pid)
    pid
  }

  private val aiConfig = JsObject("inputField" -> JsString("value"), "instruction" -> JsString("summarise"), "outputField" -> JsString("summary"))

  private def add(pid: PipelineId, kind: String, config: JsObject, enabled: Boolean = true, user: AuthenticatedUser = userA) =
    await(pipelineService.addStep(pid, CreatePipelineStepRequest(kind, config, enabled = Some(enabled)), user))

  private def aiStep(pid: PipelineId, enabled: Boolean): PipelineStepId =
    PipelineStepId(add(pid, "generatetext", aiConfig, enabled).fold(e => fail(s"seed: $e"), _.id))

  private def limitStep(pid: PipelineId): PipelineStepId =
    PipelineStepId(add(pid, "limit", JsObject("count" -> JsNumber(5))).fold(e => fail(s"seed: $e"), _.id))

  /** Everything a refused write must leave as it was. */
  private def definition(pid: PipelineId): (Seq[(String, String, Boolean, String)], Seq[String], Int) = {
    val steps = await(db.run(sql"SELECT id, op, enabled, config::text FROM pipeline_steps WHERE pipeline_id = ${pid.value} ORDER BY id"
      .as[(String, String, Boolean, String)]))
    val roots = await(db.run(sql"SELECT data_source_id FROM pipeline_roots WHERE pipeline_id = ${pid.value} ORDER BY id".as[String]))
    val sources = await(db.run(sql"SELECT count(*) FROM data_sources".as[Int].head))
    (steps, roots, sources)
  }

  private def refused[A](pid: PipelineId, reason: String)(write: => Either[ServiceError, A]): String = {
    val before = definition(pid)
    val message = write match {
      case Left(ServiceError.LiveScheduleRefused(m)) => m
      case other                                     => fail(s"expected a live-schedule refusal, got $other")
    }
    message should include(reason)
    definition(pid) shouldBe before
    message
  }

  "A step added to a live pipeline" should {

    "be refused when it is an AI step, telling the owner to slow the schedule, and an editor to ask the owner" in {
      val pid = livePipeline()
      exec(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                  VALUES ('pipeline', ${pid.value}, $userBId::uuid, 'editor', now())""")

      val toOwner  = refused(pid, "generatetext")(add(pid, "generatetext", aiConfig))
      val toEditor = refused(pid, "generatetext")(add(pid, "generatetext", aiConfig, user = userB))

      toOwner should include("Slow the schedule")
      toOwner should not include "owner"
      toEditor should include("Ask the pipeline's owner")
    }

    "be accepted when it is allowed or disabled" in {
      val pid = livePipeline()

      limitStep(pid)
      aiStep(pid, enabled = false)
      definition(pid)._1.map(_._2).sorted shouldBe Seq("generatetext", "limit")
    }

    "be refused past 20 enabled steps, on a duplicate too" in {
      val pid   = newPipeline()
      val steps = Vector.fill(20)(limitStep(pid))
      makeLive(pid)

      refused(pid, "21 enabled steps")(add(pid, "limit", JsObject("count" -> JsNumber(5))))
      refused(pid, "21 enabled steps")(await(pipelineService.duplicateStep(steps.last, userA)))
    }
  }

  "A step changed on a live pipeline" should {

    "be refused when the change switches an AI step on or makes a step read a billed source" in {
      val pid = newPipeline()
      val ai  = aiStep(pid, enabled = false)
      val union = PipelineStepId(add(pid, "union", JsObject("secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")), "mode" -> JsString("all")))
        .fold(e => fail(s"seed: $e"), _.id))
      val billed = seeds.source(userA, "bigquery")
      makeLive(pid)
      def update(id: PipelineStepId, req: UpdatePipelineStepRequest) = await(pipelineService.updateStep(id, req, userA))

      refused(pid, "generatetext")(update(ai, UpdatePipelineStepRequest(None, None, None, enabled = Some(true))))
      refused(pid, "'bigquery' source")(update(union, UpdatePipelineStepRequest(None,
        Some(JsObject("secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(billed)), "mode" -> JsString("all"))), None)))
      // An edit that adds nothing still works.
      update(ai, UpdatePipelineStepRequest(None, Some(JsObject(aiConfig.fields + ("instruction" -> JsString("shorter")))), None)).isRight shouldBe true
    }

    "still take an edit that adds nothing when it already holds an excluded step" in {
      val pid = livePipeline()
      val id  = limitStep(pid)
      // Slipped in past the guard, as a write racing the schedule could.
      exec(sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, parent_step_id, created_at, updated_at)
                  VALUES (${UUID.randomUUID().toString}, ${pid.value}, 1, 'generatetext', '{}', ${id.value}, now(), now())""")

      await(pipelineService.updateStep(id, UpdatePipelineStepRequest(None, Some(JsObject("count" -> JsNumber(7))), None), userA)).isRight shouldBe true
      limitStep(pid)
    }
  }

  "A source added as a root" should {

    "be refused for a billed kind before anything is written" in {
      val pid    = livePipeline()
      val source = seeds.source(userA, "s3")

      refused(pid, "'s3' source") {
        await(SchemaUnits.production.scoped(userA.id.value)(unit =>
          pipelineService.addRoot(pid, CreatePipelineRootRequest(Some(source)), userA, unit)))
      }
    }
  }

  "An edit of a source" should {

    // Guard: a source edit cannot turn a root a live pipeline already reads into a refused kind, so no edit path needs the rules.
    "never change the source's kind" in {
      val allowed = seeds.source(userA, "dataset")
      val billed  = DataSourceId(seeds.source(userA, "s3"))
      val s3      = await(dataSourceRepo.findByIdOwned(billed, userA)).get.asInstanceOf[S3Source]

      await(dataSourceRepo.update(s3.copy(id = DataSourceId(allowed)), userA))

      await(db.run(sql"SELECT source_type FROM data_sources WHERE id = $allowed".as[String].head)) shouldBe "dataset"
    }
  }

  "A draft save" should {

    def draft(pid: PipelineId, steps: Vector[DraftStepRequest]) = {
      val fingerprint = await(drafts.service.read(pid, userA, includeDefinition = false)).toOption.flatMap(_.fingerprint).get
      await(drafts.service.save(pid, DraftSaveRequest(fingerprint, steps, Vector.empty, None, None), userA))
    }

    def rootOf(pid: PipelineId): String =
      await(db.run(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = ${pid.value}".as[String].head))

    "be refused when it adds an AI step, and its undo when that would switch one on again" in {
      val pid  = livePipeline()
      val root = rootOf(pid)
      def ai(id: Option[String], enabled: Boolean) =
        DraftStepRequest(id, if (id.isEmpty) Some("new") else None, "generatetext", aiConfig, Some(enabled), None, None, Some(root), 0)

      refused(pid, "generatetext")(draft(pid, Vector(ai(None, enabled = true))))

      // An AI step added while the schedule is paused; going live again, a save may switch it off but no undo back on.
      // (The schedule is live before the save: the pipeline fingerprint an undo checks covers it.)
      exec(sqlu"UPDATE pipeline_schedules SET enabled = false WHERE pipeline_id = ${pid.value}")
      val stepId = aiStep(pid, enabled = true).value
      exec(sqlu"UPDATE pipeline_schedules SET enabled = true WHERE pipeline_id = ${pid.value}")
      val saved = draft(pid, Vector(ai(Some(stepId), enabled = false))).fold(e => fail(s"save: $e"), _.saved)
      refused(pid, "generatetext")(await(undoService.undo(PatchSetApplicationId(saved.applicationId), userA)))
    }
  }

  "A patch set" should {

    def apply(body: String): (StatusCode, JsObject) =
      Post("/patch-sets/apply", json(body)) ~> routesFor(userA) ~> check {
        status -> responseAs[String].parseJson.asJsObject
      }

    def stepEdit(target: JsObject, op: String, patch: Option[JsObject] = None): String =
      JsObject("edits" -> JsArray(JsObject(Map[String, JsValue]("target" -> target, "op" -> JsString(op)) ++ patch.map("patch" -> _)))).compactPrint

    def createAi(pid: PipelineId): String =
      stepEdit(JsObject("kind" -> JsString("pipelineStep"), "parentId" -> JsString(pid.value)), "create",
        Some(JsObject("type" -> JsString("generatetext"), "config" -> aiConfig)))

    "be refused when it adds an AI step, with the refusal's code" in {
      val pid    = livePipeline()
      val before = definition(pid)

      val (code, body) = apply(createAi(pid))

      code shouldBe StatusCodes.Conflict
      body.fields("code") shouldBe JsString("LIVE_SCHEDULE_REFUSED")
      body.fields("message").convertTo[String] should include("generatetext")
      definition(pid) shouldBe before
    }

    /** The steps without their ids: an undone delete comes back under a new one. */
    def shape(pid: PipelineId): Seq[(String, Boolean, String)] =
      definition(pid)._1.map { case (_, op, enabled, config) => (op, enabled, config) }.sorted

    def undoAt20(pid: PipelineId, edits: JsObject*): Unit = {
      val before = shape(pid)
      val (code, applied) = apply(JsObject("edits" -> JsArray(edits.toVector)).compactPrint)
      withClue(applied) { code shouldBe StatusCodes.OK }
      await(undoService.undo(PatchSetApplicationId(applied.fields("applicationId").convertTo[String]), userA)).left.toOption shouldBe None
      shape(pid) shouldBe before
      ()
    }

    def edit(target: (String, String), op: String, patch: Option[JsObject] = None): JsObject =
      JsObject(Map[String, JsValue](
        "target" -> JsObject("kind" -> JsString("pipelineStep"), target._1 -> JsString(target._2)), "op" -> JsString(op)
      ) ++ patch.map("patch" -> _))

    "be undone at the step limit when the undo also removes the step the set added" in {
      val pid   = newPipeline()
      val steps = Vector.fill(20)(limitStep(pid))
      makeLive(pid)

      undoAt20(pid,
        edit("id" -> steps.head.value, "delete"),
        edit("parentId" -> pid.value, "create", Some(JsObject("type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(9))))))
    }

    "be undone at the step limit when the undo also switches off the step the set switched on" in {
      val pid   = newPipeline()
      val steps = Vector.fill(20)(limitStep(pid))
      val off   = PipelineStepId(add(pid, "limit", JsObject("count" -> JsNumber(9)), enabled = false).fold(e => fail(s"seed: $e"), _.id))
      makeLive(pid)

      undoAt20(pid,
        edit("id" -> steps.head.value, "update", Some(JsObject("enabled" -> JsFalse))),
        edit("id" -> off.value, "update", Some(JsObject("enabled" -> JsTrue))))
    }

    "not be undone when the undo would put an AI step back" in {
      val pid = newPipeline()
      val ai  = aiStep(pid, enabled = true)
      val (code, applied) = apply(stepEdit(JsObject("kind" -> JsString("pipelineStep"), "id" -> JsString(ai.value)), "delete"))
      code shouldBe StatusCodes.OK
      makeLive(pid)

      refused(pid, "generatetext")(await(undoService.undo(PatchSetApplicationId(applied.fields("applicationId").convertTo[String]), userA)))
    }

    "not be undone when the undo would switch an AI step on again" in {
      val pid = newPipeline()
      val ai  = aiStep(pid, enabled = true)
      val (code, applied) = apply(stepEdit(JsObject("kind" -> JsString("pipelineStep"), "id" -> JsString(ai.value)), "update",
        Some(JsObject("enabled" -> JsFalse))))
      code shouldBe StatusCodes.OK
      makeLive(pid)

      refused(pid, "generatetext")(await(undoService.undo(PatchSetApplicationId(applied.fields("applicationId").convertTo[String]), userA)))
    }
  }
}
