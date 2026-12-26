package com.helio.api.routes.sources

import com.helio.api._
import com.helio.api.protocols.sources.RowWriteResponse
import com.helio.domain.model.StoredJson
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import com.helio.testsupport.StorableValues._
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID

/** HEL-2270: a dataset write through the real routes refuses a value or name that could not be read back, naming the row and the
 *  field and storing nothing. U+FFFF is sent both raw (as a browser does) and as its JSON escape. */
class DatasetStorableValueRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with DataSourceRoutesFixtures {

  private val Columns = """[{"name":"note","type":"string"},{"name":"amount","type":"float"}]"""

  private def jsonBody(s: String) = HttpEntity(ContentTypes.`application/json`, s)

  private def newSource(rows: String = """[["a",1]]""", columns: String = Columns): String = createDatasetSource("storable", columns, rows)

  /** The listing as text: the test client's own parser would refuse a long number. */
  private def storedRows(id: String): String = Get(s"/api/data-sources/$id/rows") ~> routes() ~> check {
    status shouldBe StatusCodes.OK
    responseAs[String]
  }

  private def notJson(request: HttpRequest): Unit =
    request ~> routes() ~> check {
      status shouldBe StatusCodes.BadRequest
      responseAs[ErrorResponse].message should include("The request body is not valid JSON.")
    }

  private def sourceCount(): Int = countRows("SELECT count(*) FROM data_sources")

  private def refused(request: HttpRequest, message: String): Unit =
    request ~> routes() ~> check {
      // Spelled out so a failing run's output holds no raw character.
      withClue(responseAs[String].replace(RawChar, "<U+FFFF>"))(status shouldBe StatusCodes.BadRequest)
      responseAs[ErrorResponse].message shouldBe message
    }

  private def createBody(columns: String, rows: String): String = s"""{"name":"x","type":"static","columns":$columns,"rows":$rows}"""

  forms.foreach { case (form, ch) =>
    s"a dataset write holding U+FFFF ($form)" should {

      "be refused on create, creating no source" in {
        cleanDb()
        val before = sourceCount()
        refused(Post("/api/data-sources", jsonBody(createBody(Columns, s"""[["x${ch}y",1]]"""))), s"row 0: field 'note' — $CharacterReason")
        sourceCount() shouldBe before
      }

      "be refused on append, replace and row edit, leaving the stored rows as they were" in {
        cleanDb()
        val id = newSource("""[]""")
        val (rowId, updatedAt) = appendOneRow(id, """["a",1]""")
        val before = storedRows(id)
        refused(Post(s"/api/data-sources/$id/rows", jsonBody(s"""{"rows":[["ok",1],["x${ch}y",1]]}""")), s"row 1: field 'note' — $CharacterReason")
        refused(Put(s"/api/data-sources/$id/rows", jsonBody(s"""{"rows":[["x${ch}y",1]]}""")), s"row 0: field 'note' — $CharacterReason")
        refused(Patch(s"/api/data-sources/$id/rows/$rowId", jsonBody(s"""{"updatedAt":"$updatedAt","data":["x${ch}y",1]}""")),
          s"row 0: field 'note' — $CharacterReason")
        storedRows(id) shouldBe before
      }

      "be refused on a dataset refresh" in {
        cleanDb()
        val id = newSource()
        val before = storedRows(id)
        refused(Post(s"/api/data-sources/$id/refresh", jsonBody(s"""{"columns":$Columns,"rows":[["x${ch}y",1]]}""")),
          s"row 0: field 'note' — $CharacterReason")
        storedRows(id) shouldBe before
      }

      "be refused as a default on a schema change" in {
        cleanDb()
        val id = newSource()
        val body = s"""{"fields":[{"name":"note","type":"string","default":"x${ch}y"},{"name":"amount","type":"float"}]}"""
        def schema(): String = Get(s"/api/data-sources/$id/schema") ~> routes() ~> check(responseAs[String])
        val before = schema()
        refused(Patch(s"/api/data-sources/$id/schema", jsonBody(body)), s"field 'note' — default $CharacterReason")
        schema() shouldBe before
      }

      "be refused in a field name, without quoting the name" in {
        cleanDb()
        val before = sourceCount()
        val columns = s"""[{"name":"note","type":"string"},{"name":"bad${ch}","type":"float"}]"""
        refused(Post("/api/data-sources", jsonBody(createBody(columns, "[]"))), s"field 2: the name contains $CharacterTail")
        sourceCount() shouldBe before
        val id = newSource()
        refused(Patch(s"/api/data-sources/$id/schema", jsonBody(s"""{"fields":$columns}""")), s"field 2: the name contains $CharacterTail")
      }
    }
  }

  "a dataset write holding a number that could not be read back" should {

    "be refused on create and append, naming the row and field and not the number" in {
      cleanDb()
      val before = sourceCount()
      Seq("1e500", "1e309", "1e-500", "1e2000000000", "1e-2000000000").foreach { n =>
        withClue(n)(refused(Post("/api/data-sources", jsonBody(createBody(Columns, s"""[["a",$n]]"""))), s"row 0: field 'amount' — $NumberReason"))
      }
      sourceCount() shouldBe before
      val id = newSource()
      refused(Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[["a",1e500]]}""")), s"row 0: field 'amount' — $NumberReason")
      storedRows(id) should not include "E+500"
    }

    "be refused inside an object cell" in {
      cleanDb()
      val columns = """[{"name":"file","type":"binary-ref"}]"""
      val id = newSource("""[]""", columns)
      refused(Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[[{"sizeBytes":1e500}]]}""")), s"row 0: field 'file' — $NumberReason")
      Seq("uffff", "u0000").foreach { code =>
        val body = s"""{"rows":[[{"a${"\\"}${code}b":1}]]}"""
        withClue(code)(refused(Post(s"/api/data-sources/$id/rows", jsonBody(body)), s"row 0: field 'file' — $CharacterReason"))
      }
    }

    "answer an exponent the parser cannot hold as a 400, as before this change" in {
      cleanDb()
      val id = newSource()
      Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[["a",1e99999999999]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        info(responseAs[ErrorResponse].message.replace('\n', ' '))
      }
    }

    "accept the edges of a double and read them back" in {
      cleanDb()
      val id = newSource("""[["a",1.7976931348623157e308],["b",5e-324],["c",0e500]]""")
      storedRows(id) should include("17976931348623157")
      Get(s"/api/data-sources/$id/preview") ~> routes() ~> check(status shouldBe StatusCodes.OK)
    }
  }

  "a long number as a default" should {
    "be stored and leave the schema, the rows and the source list readable" in {
      cleanDb()
      val columns = """[{"name":"note","type":"string"},{"name":"amount","type":"float","default":1e150}]"""
      val id = newSource("""[["a",null]]""", columns)
      Get(s"/api/data-sources/$id/schema") ~> routes() ~> check(status shouldBe StatusCodes.OK)
      Get("/api/data-sources") ~> routes() ~> check(status shouldBe StatusCodes.OK)
      Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[["b",null]]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
        responseAs[RowWriteResponse].rows.size shouldBe 1
      }
      storedRows(id) should (include("E+150") or include("0" * 150))
    }
  }

  "a row stored with U+FFFF before the check" should {
    "be listed, previewed, appended to, edited and dropped with its column" in {
      cleanDb()
      val id = newSource("""[]""")
      seedStoredRow(id, s"""["x${RawChar}y",1]""")
      storedRows(id) should include(RawChar)
      Get(s"/api/data-sources/$id/preview") ~> routes() ~> check(status shouldBe StatusCodes.OK)
      Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[["ok",2]]}""")) ~> routes() ~> check(status shouldBe StatusCodes.OK)
      val renamed = """{"fields":[{"name":"renamed","previousName":"note","type":"string"},{"name":"amount","type":"float"}]}"""
      Patch(s"/api/data-sources/$id/schema", jsonBody(renamed)) ~> routes() ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.Conflict)
        responseAs[String] should include("existing row(s) hold a value that cannot be stored; edit or delete them first")
      }
      val dropped = """{"fields":[{"name":"amount","type":"float"}],"confirmDrop":true}"""
      Patch(s"/api/data-sources/$id/schema", jsonBody(dropped)) ~> routes() ~> check(status shouldBe StatusCodes.OK)
      storedRows(id) should not include RawChar
    }

    "have its cell edited and be deleted" in {
      cleanDb()
      val id = newSource("""[]""")
      seedStoredRow(id, s"""["x${RawChar}y",1]""")
      seedStoredRow(id, s"""["z${RawChar}",2]""", seq = 101)
      val listed = Get(s"/api/data-sources/$id/rows") ~> routes() ~> check(StoredJson.parse(responseAs[String]).asJsObject)
      val stored = listed.fields("rows").convertTo[Vector[JsObject]].map(r => (r.fields("id").convertTo[String], r.fields("updatedAt").convertTo[String]))
      val (editId, editAt)     = stored.head
      val (deleteId, deleteAt) = stored(1)
      Patch(s"/api/data-sources/$id/rows/$editId", jsonBody(s"""{"updatedAt":"$editAt","data":["fixed",1]}""")) ~> routes() ~> check {
        status shouldBe StatusCodes.OK
      }
      Delete(s"/api/data-sources/$id/rows/$deleteId?updatedAt=$deleteAt") ~> routes() ~> check(status shouldBe StatusCodes.NoContent)
      storedRows(id) should (include("fixed") and not include RawChar)
    }

    "refuse a fill from a stored default holding it, and accept the write once the default is replaced" in {
      cleanDb()
      val id = newSource("""[]""")
      seedStoredSchema(id, s"""[{"name":"note","type":"string","default":"x${RawChar}y"},{"name":"amount","type":"float"}]""")
      refused(Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[[null,1]]}""")), s"row 0: field 'note' — default $CharacterReason")
      val fixed = """{"fields":[{"name":"note","type":"string","default":"ok"},{"name":"amount","type":"float"}]}"""
      Patch(s"/api/data-sources/$id/schema", jsonBody(fixed)) ~> routes() ~> check(status shouldBe StatusCodes.OK)
      Post(s"/api/data-sources/$id/rows", jsonBody("""{"rows":[[null,1]]}""")) ~> routes() ~> check(status shouldBe StatusCodes.OK)
    }
  }

  "a body the request escape does not cover" should {
    "keep today's 400 for another kind of source, 1001 raw characters, and a raw character after a backslash" in {
      cleanDb()
      val rest = s"""{"name":"x$RawChar","type":"rest_api","config":{"connectorId":"c"}}"""
      notJson(Post("/api/sources", jsonBody(rest)))
      notJson(Post("/api/data-sources", jsonBody(s"""{"name":"x$RawChar","type":"text","config":{"url":"http://localhost/a"}}""")))
      val id = newSource()
      notJson(Post(s"/api/data-sources/$id/rows", jsonBody(s"""{"rows":[["${RawChar * 1001}",1]]}""")))
      notJson(Post(s"/api/data-sources/$id/rows", jsonBody(s"""{"rows":[["\\$RawChar",1]]}""")))
      Post(s"/api/data-sources/$id/rows", jsonBody(s"""{"rows":[["${RawChar * 1000}",1]]}""")) ~> routes() ~> check {
        responseAs[ErrorResponse].message shouldBe s"row 0: field 'note' — $CharacterReason"
      }
    }

    "leave a bodyless refresh as it was" in {
      cleanDb()
      val id = newSource()
      Post(s"/api/data-sources/$id/refresh") ~> routes() ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message shouldBe "refresh is only supported for csv and static sources"
      }
    }
  }

  private def seedStoredRow(sourceId: String, data: String, seq: Long = 100L): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(
      sqlu"""INSERT INTO dataset_rows (id, data_source_id, seq, data, created_at, updated_at)
             VALUES (${UUID.randomUUID().toString}, $sourceId, $seq, $data::jsonb, now(), now())"""
    ))
  }

  private def seedStoredSchema(sourceId: String, schema: String): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"""UPDATE data_sources SET dataset_schema = $schema::jsonb WHERE id = $sourceId"""))
  }
}
