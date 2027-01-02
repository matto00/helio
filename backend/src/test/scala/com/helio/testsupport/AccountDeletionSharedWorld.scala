package com.helio.testsupport

import com.helio.services.auth.LoginThrottle
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.charset.StandardCharsets
import java.util.{Base64, UUID}

/** HEL-562 task 4.4: the world of two users who work inside each other's things. `a` stays; `u` is deleted. Sources,
 *  pipelines, roots, steps, Outputs and grants are made THROUGH THE API, by whoever the product lets make them; panels, the
 *  form entry, the alert rule and the image source are written directly. */
abstract class AccountDeletionSharedWorld extends AccountDeletionHarness {

  /** `stayer` stays, `goer` is deleted (`a` and `u` in the spec's own locals: `a` is a Matchers word as a member). */
  protected var stayer: Account = _
  protected var goer: Account   = _

  protected def call(method: HttpMethod, path: String, as: Account, body: String = ""): (Int, String) =
    browser(method, path, as.session, Option(body).filter(_.nonEmpty)) ~> routes ~> check(status.intValue -> responseAs[String])

  private def made(path: String, as: Account, body: String): JsObject = {
    val (code, answer) = call(HttpMethods.POST, path, as, body)
    withClue(s"POST $path: $answer ")(code should (be >= 200 and be < 300))
    answer.parseJson.asJsObject
  }

  private def idOf(o: JsObject): String = o.fields("id").convertTo[String]

  protected def source(as: Account, name: String, column: String): String =
    idOf(made("/api/data-sources", as,
      s"""{"type":"static","name":"$name","columns":[{"name":"k","type":"string"},{"name":"$column","type":"string"}],"rows":[["1","$name-value"]]}"""))

  protected def pipeline(name: String, rootSource: String, owner: Account = stayer): String =
    idOf(made("/api/pipelines", owner,s"""{"name":"$name","roots":[{"sourceId":"$rootSource"}]}"""))

  protected def share(pipelineId: String, owner: Account, grantee: Account, role: String = "editor"): Unit = {
    val _ = made(s"/api/pipelines/$pipelineId/permissions", owner, s"""{"granteeId":"${grantee.id}","role":"$role"}""")
  }

  protected def rootsOf(pipelineId: String): Vector[(String, String)] =
    text(s"SELECT id || ' ' || data_source_id FROM pipeline_roots WHERE pipeline_id = '$pipelineId' ORDER BY position")
      .map(_.split(" ") match { case Array(id, source) => id -> source })

  /** `as` adds a root on `sourceId`, returning the root's id. */
  protected def addRoot(pipelineId: String, as: Account, sourceId: String): String = {
    val _ = made(s"/api/pipelines/$pipelineId/roots", as, s"""{"sourceId":"$sourceId"}""")
    rootsOf(pipelineId).collectFirst { case (id, `sourceId`) => id }.get
  }

  protected def removeRoot(pipelineId: String, as: Account, rootId: String): Unit = {
    val (code, answer) = call(HttpMethods.DELETE, s"/api/pipelines/$pipelineId/roots/$rootId", as)
    withClue(answer)(code should (be >= 200 and be < 300))
    ()
  }

  protected def step(pipelineId: String, as: Account, kind: String, config: String, root: String = "", parent: String = ""): String = {
    val at = if (parent.nonEmpty) s""","parentStepId":"$parent"""" else s""","rootId":"$root""""
    idOf(made(s"/api/pipelines/$pipelineId/steps", as, s"""{"type":"$kind","config":$config$at}"""))
  }

  protected def output(pipelineId: String, as: Account, name: String, stepId: String): String =
    idOf(made(s"/api/pipelines/$pipelineId/outputs", as, s"""{"kind":"table","name":"$name","nodeStepId":"$stepId"}"""))

  /** One run as the stayer; answers "succeeded" or "failed: <why>". */
  protected def runPipeline(pipelineId: String): String = {
    val (code, answer) = call(HttpMethods.POST, s"/api/pipelines/$pipelineId/run", stayer)
    val last = text(s"SELECT status || ' ' || coalesce(error_log, '') FROM pipeline_runs WHERE pipeline_id = '$pipelineId' ORDER BY started_at DESC LIMIT 1").headOption
    last.filter(_.startsWith("succeeded")).fold(s"failed ($code): ${last.getOrElse(answer)}")(_ => "succeeded")
  }

  protected def savedRows(pipelineId: String): Vector[String] =
    text(s"SELECT concat_ws('|', node_step_id, root_id, row_index, data::text) FROM node_snapshots WHERE pipeline_id = '$pipelineId' ORDER BY 1")

  protected def join(sourceId: String): String =
    s"""{"secondaryInput":{"kind":"source","dataSourceId":"$sourceId"},"joinKey":"k","joinType":"left"}"""
  protected def union(sourceId: String): String =
    s"""{"secondaryInput":{"kind":"source","dataSourceId":"$sourceId"},"mode":"byPosition"}"""
  protected def lookup(sourceId: String): String =
    s"""{"secondaryInput":{"kind":"source","dataSourceId":"$sourceId"},"sourceKey":"k","lookupKey":"k","columns":["w"]}"""
  protected def upsert(sourceId: String): String =
    s"""{"target":{"kind":"existingSource","dataSourceId":"$sourceId"},"mode":"append"}"""
  protected val limit = """{"count":5}"""

  protected val dashboard: String = UUID.randomUUID().toString
  protected val formFile          = "form-uploads/33333333-3333-3333-3333-333333333333.png"
  protected val imageFile         = "images/u-image.png"
  protected val imageSource: String = UUID.randomUUID().toString

  protected def seedDashboard(owner: Account, id: String, name: String): Unit = script(
    s"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
        VALUES ('$id', '$name', '${owner.id}', now(), now(), '{"background":"transparent","gridBackground":"transparent"}',
                '{"lg":[],"md":[],"sm":[],"xs":[]}', '${owner.id}')"""
  )

  protected def seedPanel(id: String, owner: Account, kind: String, extraColumns: String = "", extraValues: String = ""): Unit = script(
    s"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, owner_id, kind$extraColumns)
        VALUES ('$id', '$dashboard', '$id', '${owner.id}', now(), now(), '{}', '${owner.id}', '$kind'$extraValues)"""
  )

  protected def seedImageSource(): Unit = {
    // A real 1x1 PNG: a run reads the image's dimensions.
    val png = Base64.getDecoder.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
    await(files.write(imageFile, png))
    script(
      s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
          VALUES ('$imageSource', 'u image', 'image', '{"path":"$imageFile"}', '${goer.id}', now(), now())"""
    )
  }

  protected def requestDeletion(account: Account): Unit = {
    val (code, answer) = call(HttpMethods.POST, "/api/account/deletion", account, s"""{"password":"${account.password}"}""")
    withClue(answer)(code shouldBe StatusCodes.Accepted.intValue)
    ()
  }

  /** Every row of `a`'s account in every table that holds user data ([[AccountDeletionSchema.rowsOf]]), keyed by table and
   *  row, as column -> value. */
  protected def everythingOfA(): Map[String, Map[String, String]] = {
    val attempts = JsString(LoginThrottle.emailKey(stayer.email))
    await(AccountDeletionSchema.rowsOf(superDb, stayer.id, (table, row) => table match {
      case "login_attempts"          => row("email_key") == attempts
      case "stored_object_deletions" => row("storage_key").compactPrint.contains("stay562")
      case _                         => false
    })(executor))
  }
}
