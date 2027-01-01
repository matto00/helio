package com.helio.api.routes.sources

import com.helio.domain.connectors.SqlSyncMessages
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-2279 D8: creating and editing the sync settings of a SQL source, its state, and "start over". */
class SqlSyncSettingsRoutesSpec extends SqlSyncRouteFixture {

  override protected def auditEventRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): AuditEventRepository =
    new AuditEventRepository(ctx)(ec)

  private def patch(id: String, config: Seq[(String, JsValue)], clear: Option[Boolean] = None, user: String = userA): (Int, String) =
    call(HttpMethods.PATCH, s"/api/data-sources/$id", user,
      Some(JsObject(Map[String, JsValue]("config" -> JsObject(config: _*)) ++ clear.map(c => "clearStoredRows" -> JsBoolean(c)))))

  private def refusalIn(text: String): String = text.parseJson.asJsObject.fields("message").convertTo[String]

  private def stored(id: String, column: String): String =
    await(superDb.run(sql"SELECT #$column::text FROM data_sources WHERE id = $id".as[String].head))

  private def config(id: String): JsObject = stored(id, "config").parseJson.asJsObject

  private def columns(id: String): Map[String, String] =
    stored(id, "inferred_schema").parseJson.asInstanceOf[JsArray].elements
      .map(_.asJsObject).map(f => f.fields("name").convertTo[String] -> f.fields("type").convertTo[String]).toMap

  private def sources: Int = await(superDb.run(sql"SELECT count(*) FROM data_sources".as[Int].head))

  private def sync(id: String): Unit = { ok(HttpMethods.POST, s"/api/sources/$id/refresh"); () }

  private def syncState(id: String): Map[String, JsValue] = ok(HttpMethods.GET, s"/api/sources/$id/sync-state").asJsObject.fields

  private def auditedKeys(id: String): Vector[(String, String)] = {
    val wanted = sql"SELECT action, metadata::text FROM audit_events WHERE resource_id = $id ORDER BY created_at".as[(String, String)]
    Thread.sleep(300) // the audit row is written after the answer
    await(superDb.run(wanted))
  }

  private def numbered(ids: Int*): String = {
    val name = newTable("id int, total int, label text")
    ids.foreach(i => exec(s"INSERT INTO $name VALUES ($i, ${i * 10}, 'row $i')"))
    name
  }

  "creating an incremental source" should {
    "be refused with the run's text, and save nothing, for a column it cannot use" in {
      val name = numbered(1, 2)
      val nulls = numbered(1)
      exec(s"INSERT INTO $nulls VALUES (NULL, 1, 'x')")
      val before = sources
      Seq(
        sqlConfig(s"SELECT * FROM $name", incremental("number"): _*)       -> SqlSyncMessages.columnMissing("number"),
        sqlConfig(s"SELECT * FROM $name", incremental("label"): _*)        -> SqlSyncMessages.typeNotAllowed("label"),
        sqlConfig(s"SELECT * FROM $nulls", incremental(): _*)              -> SqlSyncMessages.nullValues("id"),
        sqlConfig(s"SELECT id, total AS id FROM $name", incremental(): _*) -> SqlSyncMessages.DuplicateName
      ).foreach { case (body, text) =>
        val (code, answer) = createSql(body)
        withClue(answer)((code, refusalIn(answer)) shouldBe ((400, text)))
      }
      sources shouldBe before
    }

    "save a query the database refuses, and say why, as for any source" in {
      val (code, answer) = createSql(sqlConfig("SELECT * FROM no_such_table", incremental(): _*))
      withClue(answer)(code shouldBe 201)
      answer should include("fetchError")
      config(idOf(answer)).fields("cursorColumn") shouldBe JsString("id")
    }
  }

  "a new query that keeps the rows" should {
    "keep rows and last value, list old and new columns, and type a column that starts empty by its first value" in {
      val name = numbered(1, 2)
      val id   = idOf(createSql(sqlConfig(s"SELECT id, total FROM $name", incremental(): _*))._2)
      sync(id)
      val before = state(id)
      exec(s"ALTER TABLE $name ADD COLUMN later int")
      val (code, answer) = patch(id, Seq("query" -> JsString(s"SELECT id, label, later FROM $name")))
      withClue(answer)(code shouldBe 200)
      answer should not include "fetchError"
      state(id) shouldBe before
      columns(id).keySet shouldBe Set("id", "total", "label", "later")
      exec(s"INSERT INTO $name VALUES (3, 30, 'row 3', 7)")
      sync(id)
      storedCount(id) shouldBe 3
      columns(id)("later") shouldBe "integer"
      columns(id)("total") shouldBe "integer"
    }

    "not turn a number column into text when the sample holds it empty" in {
      val name = numbered(1, 2)
      val id   = source(name)
      sync(id)
      patch(id, Seq("query" -> JsString(s"SELECT id, CAST(NULL AS text) AS total FROM $name")))._1 shouldBe 200
      columns(id)("total") shouldBe "integer"
    }

    "be refused, and change nothing, when the new query has no usable cursor column of the same kind" in {
      val name = numbered(1, 2)
      val id   = source(name)
      sync(id)
      val before = (state(id), config(id))
      Seq(
        s"SELECT total FROM $name"                                     -> SqlSyncMessages.columnMissing("id"),
        s"SELECT CAST('2026-01-01' AS date) AS id, total FROM $name" -> SqlSyncMessages.typeChanged("id")
      ).foreach { case (query, text) =>
        val (code, answer) = patch(id, Seq("query" -> JsString(query)))
        withClue(answer)((code, refusalIn(answer)) shouldBe ((400, text)))
      }
      (state(id), config(id)) shouldBe before
      patch(id, Seq("query" -> JsString(s"SELECT CAST('2026-01-01' AS date) AS id FROM $name")), clear = Some(true))._1 shouldBe 200
      storedCount(id) shouldBe 0
    }

    "remove rows and last value when asked to" in {
      val name = numbered(1, 2)
      val id   = source(name)
      sync(id)
      patch(id, Seq("query" -> JsString(s"SELECT id, total FROM $name")), clear = Some(true))._1 shouldBe 200
      storedCount(id) shouldBe 0
      syncState(id).get("lastValue") shouldBe None
      columns(id).keySet shouldBe Set("id", "total")
    }
  }

  "another column, or back to all rows" should {
    "be 409 with the number of rows until confirmed, then remove them" in {
      val name = numbered(1, 2, 3)
      val id   = source(name)
      sync(id)
      val before = (state(id), config(id))
      val other  = Seq("cursorColumn" -> JsString("total"))
      val whole  = Seq("syncMode" -> JsString("replace"), "cursorColumn" -> JsNull)
      Seq(other, whole).foreach { edit =>
        val (code, answer) = patch(id, edit)
        withClue(answer)((code, refusalIn(answer)) shouldBe ((409, SqlSyncMessages.rowsWouldBeRemoved(3))))
      }
      (state(id), config(id)) shouldBe before
      patch(id, other, clear = Some(true))._1 shouldBe 200
      storedCount(id) shouldBe 0
      config(id).fields("cursorColumn") shouldBe JsString("total")
      sync(id)
      patch(id, whole, clear = Some(true))._1 shouldBe 200
      storedCount(id) shouldBe 0
      config(id).fields.keySet should not contain "syncMode"
      config(id).fields.keySet should not contain "cursorColumn"
      rowCount(run(pipeline(id))) shouldBe 3
    }

    "say one stored row in the singular" in {
      val id = source(numbered(1))
      sync(id)
      val (code, answer) = patch(id, Seq("cursorColumn" -> JsString("total")))
      withClue(answer)((code, refusalIn(answer)) shouldBe
        ((409, "This change removes the 1 stored row. Send clearStoredRows: true to confirm")))
    }

    "need no confirmation while nothing is stored, and a switch to new rows only removes what an older version left" in {
      val name     = numbered(1, 2)
      val (_, out) = createSql(sqlConfig(s"SELECT * FROM $name"))
      val id       = idOf(out)
      patch(id, incremental().toSeq)._1 shouldBe 200
      sync(id)
      // An older server drops the two keys and leaves the rows.
      exec(s"UPDATE data_sources SET config = (config::jsonb - 'syncMode' - 'cursorColumn') WHERE id = '$id'")
      patch(id, incremental().toSeq)._1 shouldBe 200
      storedCount(id) shouldBe 0
    }

    "be refused for a column the database shows to be unusable" in {
      val name = numbered(1, 2)
      val id   = source(name)
      val (code, answer) = patch(id, Seq("cursorColumn" -> JsString("label")))
      withClue(answer)((code, refusalIn(answer)) shouldBe ((400, SqlSyncMessages.typeNotAllowed("label"))))
      config(id).fields("cursorColumn") shouldBe JsString("id")
    }
  }

  "clearStoredRows" should {
    "be 400 without a change of query, column or mode, on another kind of source and without a config" in {
      val name = numbered(1)
      val id   = source(name)
      sync(id)
      patch(id, Seq("rowCap" -> JsNumber(5)), clear = Some(true))._1 shouldBe 400
      patch(id, Seq("query" -> JsString(s"SELECT * FROM $name")), clear = Some(true))._1 shouldBe 400
      call(HttpMethods.PATCH, s"/api/data-sources/$id", userA,
        Some(JsObject("name" -> JsString("n"), "clearStoredRows" -> JsBoolean(true))))._1 shouldBe 400
      storedCount(id) shouldBe 1
      stored(id, "name") shouldBe "orders"
      val other = ok(HttpMethods.POST, "/api/data-sources", userA, Some(JsObject("name" -> JsString("s"), "type" -> JsString("static"),
        "columns" -> JsArray(JsObject("name" -> JsString("a"), "type" -> JsString("string"))), "rows" -> JsArray()))).asJsObject
      patch(other.fields("id").convertTo[String], Seq("query" -> JsString("SELECT 1")), clear = Some(true))._1 shouldBe 400
    }
  }

  "the sync state and start over" should {
    "tell the owner what is stored and remove it, so the next run reads the newest rows" in {
      val name = numbered(1, 2, 3)
      val id   = source(name, rowCap = Some(2))
      syncState(id) shouldBe Map("syncMode" -> JsString("incremental"), "cursorColumn" -> JsString("id"), "storedRows" -> JsNumber(0),
        "droppedRows" -> JsNumber(0), "moreRowsWaiting" -> JsFalse, "olderRowsUnread" -> JsFalse)
      sync(id)
      val synced = syncState(id)
      (synced("storedRows"), synced("lastValue"), synced("olderRowsUnread")) shouldBe ((JsNumber(2), JsString("3"), JsTrue))
      synced.keySet should contain("lastSyncedAt")
      val pipelineId = pipeline(id)
      call(HttpMethods.DELETE, s"/api/sources/$id/stored-rows")._1 shouldBe 204
      storedCount(id) shouldBe 0
      syncState(id).keySet should not contain "lastValue"
      syncState(id).keySet should not contain "lastSyncedAt"
      rowCount(run(pipelineId)) shouldBe 2
    }

    "answer the newest of nothing for a source that reads all rows, and 404 for another kind" in {
      val (_, out) = createSql(sqlConfig(s"SELECT * FROM ${numbered(1)}"))
      syncState(idOf(out))("syncMode") shouldBe JsString("replace")
      call(HttpMethods.GET, "/api/sources/no-such-source/sync-state")._1 shouldBe 404
      call(HttpMethods.DELETE, "/api/sources/no-such-source/stored-rows")._1 shouldBe 404
    }

    "be closed to everyone but the owner, an editor of a pipeline included" in {
      val name       = numbered(1, 2)
      val id         = source(name)
      val pipelineId = pipeline(id)
      await(superDb.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                               VALUES ('pipeline', $pipelineId, $userB::uuid, 'editor', now())"""))
      sync(id)
      val before = (state(id), config(id))
      call(HttpMethods.GET, s"/api/sources/$id/sync-state", userB)._1 shouldBe 404
      call(HttpMethods.DELETE, s"/api/sources/$id/stored-rows", userB)._1 shouldBe 404
      patch(id, Seq("cursorColumn" -> JsString("total")), clear = Some(true), user = userB)._1 shouldBe 404
      (state(id), config(id)) shouldBe before
    }

    "leave an audit row with key names and no value" in {
      val name = numbered(1, 2)
      val id   = source(name)
      sync(id)
      patch(id, Seq("cursorColumn" -> JsString("total")), clear = Some(true))._1 shouldBe 200
      sync(id)
      ok(HttpMethods.DELETE, s"/api/sources/$id/stored-rows")
      val rows = auditedKeys(id)
      rows.map(_._1) should contain allOf ("data_source.update", "data_source.rows.clear")
      rows.collect { case ("data_source.update", metadata) => metadata.parseJson } shouldBe
        Vector(JsObject("changedKeys" -> JsArray(JsString("cursorColumn"))))
      rows.map(_._2).mkString should not include "total"
    }
  }
}
