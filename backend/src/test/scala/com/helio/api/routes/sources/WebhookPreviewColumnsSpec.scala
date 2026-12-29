package com.helio.api.routes.sources

import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.model.DataSourceId
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2285: the preview of a `webhook` source has every column of its stored schema, in schema order, in both sync modes. */
class WebhookPreviewColumnsSpec extends WebhookIncrementalFixture {

  private val Columns = Vector("Zip", "a10", "a2", "address.city", "address.zip", "age", "id")

  private def nested(i: Int): String = {
    val zip = if (i > 10) s""","zip":"0150"""" else ""
    s"""{"id":$i,"age":30,"a2":"x","a10":"y","Zip":"z","address":{"city":"Oslo"$zip}}"""
  }

  private def schemaNames(id: String): Vector[String] =
    storedSchema(id).parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name").asInstanceOf[JsString].value)

  /** The names over all the rows a run reads, not the sample its reply holds. */
  private def runColumns(id: String): Set[String] = {
    val repo   = new DataSourceRepository(ctx)(system.dispatcher)
    val engine = new InProcessPipelineEngine(fileSystem = null)(system.dispatcher)
    val source = Await.result(repo.findByIdInternal(DataSourceId(id)), 10.seconds).getOrElse(fail("no source"))
    Await.result(engine.loadRowsWithStats(source, repo), 30.seconds)._1.flatMap(_.keySet).toSet
  }

  /** The order of keys is read in the reply's text: the parser sorts them. The first row holds every column, so each name's first occurrence is there. */
  private def assertOrdered(id: String, expected: Vector[String]): Unit = {
    val body = send(req(HttpMethods.GET, s"/api/sources/$id/preview", userA)).body
    val at   = expected.map(name => body.indexOf(s""""$name":"""))
    withClue(body.take(400)) {
      at.min should be >= 0
      at shouldBe at.sorted
    }
  }

  private def rows(id: String): Vector[JsObject] = previewRows(id).map(_.asJsObject)

  "the preview of a webhook source" should {

    "have the columns of the stored schema and of a run, in order, when one starts after the shown rows (replace)" in {
      val (id, token) = newHook()
      accept(id, token, (1 to 12).map(nested).mkString("[", ",", "]"))
      val shown = rows(id)

      schemaNames(id) shouldBe Columns
      runColumns(id) shouldBe Columns.toSet
      shown should have size 10
      shown.flatMap(_.fields.keySet).toSet shouldBe Columns.toSet
      shown.head.fields("address.zip") shouldBe JsNull
      shown.head.fields("address.city") shouldBe JsString("Oslo")
      shown.tail.foreach(_.fields.keySet shouldBe Columns.toSet - "address.zip")
      assertOrdered(id, Columns)
    }

    "show a column only older deliveries hold, as null (incremental)" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"id":0,"a":{"old":1}}""")
      accept(id, token, numbered(1, 10, "id"))
      val shown = rows(id)

      shown.map(_.fields("id")) shouldBe (1 to 10).map(JsNumber(_)).toVector
      shown.head.fields("a.old") shouldBe JsNull
      schemaNames(id) shouldBe Vector("a.old", "id")
      runColumns(id) shouldBe Set("a.old", "id")
      assertOrdered(id, Vector("a.old", "id"))
    }

    "show a column whose rows were dropped, as the stored schema keeps it (incremental)" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"id":0,"gone":1}""")
      accept(id, token, numbered(1, 10000, "id"))

      storedRows(id).flatMap(_.fields.keySet).toSet shouldBe Set("id")
      schemaNames(id) shouldBe Vector("gone", "id")
      rows(id).head.fields.get("gone") shouldBe Some(JsNull)
      // The one stated difference from a run: a run reads rows, and none holds the column any more.
      runColumns(id) shouldBe Set("id")
    }

    "preview no rows for a source with none" in {
      val (id, _) = newHook()
      previewRows(id) shouldBe empty
    }
  }
}
