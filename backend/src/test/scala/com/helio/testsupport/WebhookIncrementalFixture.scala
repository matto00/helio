package com.helio.testsupport

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Connection
import java.time.Instant
import scala.concurrent.ExecutionContext

/** HEL-606: webhook sources in `incremental` mode, driven through the routes, with the runs that read them. */
abstract class WebhookIncrementalFixture extends WebhookIngestFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)

  protected def createReply(user: String, syncMode: Option[String], name: String = "hook"): Reply = {
    val config = syncMode.fold(JsObject.empty)(m => JsObject("syncMode" -> JsString(m)))
    val body   = JsObject("name" -> JsString(name), "type" -> JsString("webhook"), "config" -> config).compactPrint
    send(req(HttpMethods.POST, "/api/sources", user, Some(body)))
  }

  /** A fresh source of `user` in `incremental` mode with a fresh token. */
  protected def newIncremental(user: String = userA): (String, String) = {
    val reply = createReply(user, Some("incremental"))
    assert(reply.status == 201, s"create answered ${reply.status}: ${reply.body}")
    val id = reply.json.fields("source").asJsObject.fields("id").asInstanceOf[JsString].value
    id -> mint(user, id)
  }

  protected def patchSource(id: String, body: JsObject, user: String = userA): Reply =
    send(req(HttpMethods.PATCH, s"/api/data-sources/$id", user, Some(body.compactPrint)))

  protected def switchMode(id: String, mode: String, user: String = userA): Reply =
    patchSource(id, JsObject("config" -> JsObject("syncMode" -> JsString(mode))), user)

  protected def accept(id: String, token: String, body: String): Unit = {
    val reply = post(id, token, body)
    assert(reply.status == 200, s"delivery answered ${reply.status}: ${reply.body.take(300)}")
  }

  private def unarmedPayloads(id: String): Int =
    await(privilegedDb.run(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id AND NOT run_armed".as[Int].head))

  /** [[accept]], then waits for the arming the delivery starts in the background after its answer (only where auto-run is wired). A spec
   *  that resets what arming writes must post through this: otherwise a late step writes after the reset. A step marks its delivery and
   *  every earlier one, so when every delivery is posted this way, only a delivery's own step can have marked it, and none is left running. */
  protected def acceptArmed(id: String, token: String, body: String): Unit = {
    accept(id, token, body)
    eventually(unarmedPayloads(id) == 0)
  }

  /** `[{"<key>": from}, ...]`, `count` rows. */
  protected def numbered(from: Int, count: Int, key: String = "n"): String =
    (from until from + count).map(i => s"""{"$key":$i}""").mkString("[", ",", "]")

  protected def pipelineOver(sourceIds: String*): String = {
    val roots = JsArray(sourceIds.map(s => JsObject("sourceId" -> JsString(s))).toVector)
    val reply = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(JsObject("name" -> JsString("p"), "roots" -> roots).compactPrint)))
    assert(reply.status == 201, s"pipeline create answered ${reply.status}: ${reply.body}")
    reply.json.fields("id").asInstanceOf[JsString].value
  }

  protected def runReply(pipelineId: String): Reply = send(req(HttpMethods.POST, s"/api/pipelines/$pipelineId/run", userA))

  protected def runResult(pipelineId: String): JsObject = {
    val reply = runReply(pipelineId)
    assert(reply.status == 200, s"run answered ${reply.status}: ${reply.body.take(300)}")
    reply.json
  }

  protected def rowCountOf(result: JsObject): Int = result.fields("rowCount").asInstanceOf[JsNumber].value.toIntExact

  protected def tokenStatus(id: String): JsObject = {
    val reply = send(req(HttpMethods.GET, s"/api/data-sources/$id/ingest-token", userA))
    assert(reply.status == 200, s"status answered ${reply.status}: ${reply.body}")
    reply.json
  }

  private def number(o: JsObject, key: String): Long = o.fields(key).asInstanceOf[JsNumber].value.toLongExact

  /** `(rowCount, byteCount, droppedRows)` of the token status' `stored`. */
  protected def stored(id: String): (Long, Long, Long) = {
    val s = tokenStatus(id).fields.getOrElse("stored", fail("no `stored` in the token status")).asJsObject
    (number(s, "rowCount"), number(s, "byteCount"), number(s, "droppedRows"))
  }

  /** Every stored row, oldest first, read past RLS. Leading rows already dropped from a delivery are left out. */
  protected def storedRows(id: String): Vector[JsObject] =
    // Read through `to_jsonb`, so the same query runs (and the specs fail on behaviour) before the column exists.
    await(privilegedDb.run(sql"""SELECT rows, coalesce((to_jsonb(p) ->> 'skipped_rows')::int, 0) FROM webhook_payloads p
                                  WHERE data_source_id = $id ORDER BY seq""".as[(String, Int)]))
      .flatMap { case (text, skipped) => text.parseJson.asInstanceOf[JsArray].elements.drop(skipped).map(_.asJsObject) }

  /** The stored column list as `name -> (type, nullable)`. */
  protected def columns(id: String): Map[String, (String, Boolean)] =
    storedSchema(id).parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject).map { f =>
      f.fields("name").asInstanceOf[JsString].value ->
        (f.fields("type").asInstanceOf[JsString].value -> f.fields.get("nullable").contains(JsBoolean(true)))
    }.toMap

  protected def storedConfig(id: String): JsObject =
    await(privilegedDb.run(sql"SELECT config::text FROM data_sources WHERE id = $id".as[String].head)).parseJson.asJsObject

  protected def eventually(check: => Boolean): Unit = {
    val deadline = Instant.now().plusSeconds(15)
    while (!check && Instant.now().isBefore(deadline)) Thread.sleep(20)
    check shouldBe true
  }

  /** A superuser connection with its own open transaction, rolled back when `body` ends. */
  protected def holding[T](body: Connection => T): T = {
    val pool = newPool(None, size = 1)
    val c    = pool.source.createConnection()
    try {
      c.setAutoCommit(false)
      body(c)
    } finally {
      c.rollback(); c.close(); pool.close()
    }
  }

  protected def sqlOn(c: Connection, statement: String): Unit = {
    val s = c.createStatement()
    try { s.execute(statement); () } finally s.close()
  }

  /** How many backends wait for a lock now: the barrier of the concurrency specs. */
  protected def lockWaiters(): Int =
    await(superDb.run(sql"SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()".as[Int].head))
}
