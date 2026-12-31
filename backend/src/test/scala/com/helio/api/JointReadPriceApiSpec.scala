package com.helio.api

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.testsupport.{CountingDataSource, StatementLog, TwoUserRlsApiFixture}
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.postgresql.util.PSQLException
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2276 D13 over the whole route tree on a real RLS database: a run and a backfill raise the version of what they
 *  write, sorted reads of a large table cost more, a foreign table costs one, and a refused request reads no rows. */
class JointReadPriceApiSpec extends TwoUserRlsApiFixture with Eventually {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(20, Seconds), Span(100, Millis))

  private val statements = new StatementLog
  // A backfill needs to know the pipeline has succeeded once.
  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository =
    new PipelineRunRepository(ctx)(ec)
  override protected def wrapPool(role: Option[String], ds: DataSource): DataSource =
    if (role.contains("helio_privileged")) CountingDataSource.wrap(ds, new AtomicInteger(0), statements, "privileged") else ds

  private implicit lazy val ec: ExecutionContext = system.toTyped.executionContext
  private implicit lazy val mat: Materializer    = SystemMaterializer(system.toTyped).materializer
  private lazy val handler: HttpRequest => Future[HttpResponse] = Route.toFunction(routes)(system.toTyped)

  private def call(method: HttpMethod, path: String, user: String, body: Option[String] = None): (Int, String) = {
    val res = await(handler(req(method, path, user, body)))
    res.status.intValue -> await(res.entity.toStrict(60.seconds)).data.utf8String
  }

  private def created(path: String, user: String, body: String): String = {
    val (status, text) = call(HttpMethods.POST, path, user, Some(body))
    withClue(s"POST $path $text: ") { status should (be >= 200 and be < 300) }
    text.parseJson.asJsObject.fields.get("id").map(_.convertTo[String]).getOrElse("")
  }

  private def seed(user: String): (String, String) = {
    val source = created("/api/data-sources", user,
      """{"name":"s","type":"static","columns":[{"name":"name","type":"string"}],"rows":[["a"],["b"]]}""")
    val pipeline = created("/api/pipelines", user, s"""{"name":"p","roots":[{"sourceId":"$source"}]}""")
    val table    = created(s"/api/pipelines/$pipeline/outputs", user, """{"kind":"table","name":"t","config":{}}""")
    created(s"/api/pipelines/$pipeline/run", user, "{}")
    pipeline -> table
  }

  private def versions(pipeline: String): Set[(Option[String], String)] =
    await(superDb.run(
      sql"SELECT node_step_id, version::text FROM node_snapshot_versions WHERE pipeline_id = $pipeline".as[(Option[String], String)]
    )).toSet

  private def changeSourceRow(pipeline: String, from: String, to: String): Unit = {
    await(superDb.run(
      sqlu"""UPDATE dataset_rows SET data = jsonb_build_array($to::text) WHERE data ->> 0 = $from
             AND data_source_id IN (SELECT data_source_id FROM pipeline_roots WHERE pipeline_id = $pipeline)"""
    )) shouldBe 1
  }

  private def reads(user: String, output: String, n: Int): Int = {
    val read = JsObject("kind" -> JsString("rows"), "outputId" -> JsString(output), "offset" -> JsNumber(0),
      "limit" -> JsNumber(1), "sort" -> JsString("name:asc"))
    call(HttpMethods.POST, "/api/run-reads", user, Some(JsObject("reads" -> JsArray(Vector.fill(n)(read))).compactPrint))._1
  }

  private def grow(pipeline: String, rows: Int): Unit = {
    await(superDb.run(sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, root_id, row_index, data)
                             SELECT pipeline_id, node_step_id, root_id, i, data FROM node_snapshots, generate_series(2, ${rows - 1}) AS i
                             WHERE pipeline_id = $pipeline AND row_index = 0"""))
    ()
  }

  "the version of saved rows" should {
    "be raised by a run that changes them, and by the backfill of an Output added later" in {
      val (pipeline, _) = seed(userB)
      val first         = versions(pipeline)
      first should have size 1
      changeSourceRow(pipeline, "b", "c")
      created(s"/api/pipelines/$pipeline/run", userB, "{}")
      val second = versions(pipeline)
      second should have size 1
      second should not be first

      val step = created(s"/api/pipelines/$pipeline/steps", userB, """{"type":"limit","config":{"count":1}}""")
      created(s"/api/pipelines/$pipeline/outputs", userB, s"""{"kind":"table","name":"t2","nodeStepId":"$step","config":{}}""")
      eventually(versions(pipeline).map(_._1) should contain(Some(step)))
    }

    // HEL-2258 D14: pages follow the run, so an unchanged run must still finish and record itself.
    "be kept by a run that changes nothing, which still succeeds and adds its history point" in {
      val (pipeline, _) = seed(userB)
      val first         = versions(pipeline)
      def points        = await(superDb.run(sql"SELECT count(*) FROM output_snapshot_history WHERE pipeline_id = $pipeline".as[Int].head))
      def lastRun       = await(superDb.run(sql"SELECT last_run_at::text || ' ' || last_run_status FROM pipelines WHERE id = $pipeline".as[String].head))
      val (before, ran) = (points, lastRun)
      created(s"/api/pipelines/$pipeline/run", userB, "{}")
      versions(pipeline) shouldBe first
      points shouldBe before + 1
      lastRun should not be ran
      lastRun should endWith("succeeded")
    }
  }

  "a joint request after a run that changed one saved row" should {
    "answer with the new row, for a root node and a step node" in {
      val (pipeline, table) = seed(userB)
      val step = created(s"/api/pipelines/$pipeline/steps", userB, """{"type":"limit","config":{"count":10}}""")
      val onStep = created(s"/api/pipelines/$pipeline/outputs", userB, s"""{"kind":"table","name":"t2","nodeStepId":"$step","config":{}}""")
      eventually(versions(pipeline).map(_._1) should contain(Some(step)))
      created(s"/api/pipelines/$pipeline/run", userB, "{}")
      def names(output: String): String = {
        val read = JsObject("kind" -> JsString("rows"), "outputId" -> JsString(output), "offset" -> JsNumber(0),
          "limit" -> JsNumber(10), "sort" -> JsString("name:asc"))
        call(HttpMethods.POST, "/api/run-reads", userB, Some(JsObject("reads" -> JsArray(read)).compactPrint))._2
      }
      def ids = await(superDb.run(sql"SELECT id FROM node_snapshots WHERE pipeline_id = $pipeline ORDER BY id".as[Long]))
      Seq(table, onStep).foreach(names(_) should include(""""name":"b""""))
      val before = ids

      changeSourceRow(pipeline, "b", "c")
      created(s"/api/pipelines/$pipeline/run", userB, "{}")

      ids shouldBe before // changed in place
      Seq(table, onStep).foreach { output =>
        val answer = names(output)
        answer should include(""""name":"c"""")
        answer should not include """"name":"b""""
      }
    }
  }

  // The real app role, so the forced policies of V178 decide, as they would for any read that is not the server's own.
  "the version rows under row-level security" should {
    "be visible to the pipeline's owner, and neither seen nor written by a stranger" in {
      val (pipeline, _) = seed(userB)
      def seen(user: String) = await(ctx.withUserContext(user)(
        sql"SELECT count(*) FROM node_snapshot_versions WHERE pipeline_id = $pipeline".as[Int].head
      ))
      seen(userB) shouldBe 1
      seen(userC) shouldBe 0

      an[PSQLException] shouldBe thrownBy(await(ctx.withUserContext(userC)(
        sqlu"""INSERT INTO node_snapshot_versions (pipeline_id, root_id, version)
               VALUES ($pipeline, 'forged', gen_random_uuid())"""
      )))
      await(ctx.withUserContext(userC)(sqlu"UPDATE node_snapshot_versions SET version = gen_random_uuid() WHERE pipeline_id = $pipeline")) shouldBe 0
      await(ctx.withUserContext(userC)(sqlu"DELETE FROM node_snapshot_versions WHERE pipeline_id = $pipeline")) shouldBe 0
      seen(userB) shouldBe 1
    }
  }

  "a joint request over HTTP" should {
    "cost more for sorted reads of a large table, one for a foreign one, and read no rows when refused" in {
      val (pipeline, table) = seed(userA)
      grow(pipeline, 10000) // a sorted read of it now costs 2

      reads(userC, table, 100) shouldBe 200 // foreign: each line is a 404, and each cost 1
      reads(userC, table, 100) shouldBe 200

      reads(userA, table, 100) shouldBe 200 // 100 reads of 2: the whole burst
      statements.clear()
      reads(userA, table, 100) shouldBe 429
      val touched = statements.snapshot().map(_.toString).filter(_.contains("node_snapshots"))
      touched should not be empty // it was weighed
      every(touched) should include("row_index DESC LIMIT 1")
    }
  }
}
