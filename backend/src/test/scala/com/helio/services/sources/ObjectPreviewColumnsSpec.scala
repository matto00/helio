package com.helio.services.sources

import com.helio.domain.connectors.{FakeObject, MultiObjectHarness}
import com.helio.domain.engine.{FileSourceMessages, SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.DataSourceId
import com.helio.services.ServiceError
import com.helio.testsupport.SameHashNames
import org.scalatest.BeforeAndAfterAll
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2268: the preview of a `gcs` or `s3` source over nested JSON has the columns its stored schema and a run have, in every mode, through the
 *  real service over the vendor's fake bucket. */
trait ObjectPreviewColumnsBehaviours extends BeforeAndAfterAll { this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness =>

  override def beforeAll(): Unit = { super.beforeAll(); startFixture() }
  override def afterAll(): Unit = { stopFixture(); super.afterAll() }

  private def nestedRow(i: Int): String = s"""{"id":$i,"address":{"city":"Oslo","geo":{"lat":1.5}}}"""
  private val NestedColumns             = Set("address.city", "address.geo.lat", "id")

  private def array(rows: Seq[String]): String = rows.mkString("[", ",", "]")

  protected def serveFile(key: String, body: String): Unit = serve(Seq(FakeObject(key, body)), 1000, _ => None, None)

  /** A single-object source over `body`, whether or not its first read inferred a schema. */
  protected def singleSource(name: String, key: String, body: String): DataSourceId = {
    serveFile(key, body)
    DataSourceId(create(name, key, None).fold(err => fail(s"create failed: ${err.message}"), identity).source.id)
  }

  protected def previewRows(id: DataSourceId): Vector[JsObject] =
    await(service.preview(id, user)).fold(err => fail(s"preview failed: ${err.message}"), _.rows.map(_.asJsObject))

  protected def columns(rows: Vector[JsObject]): Set[String] = rows.flatMap(_.fields.keySet).toSet

  protected def runColumns(id: DataSourceId): Set[String] = {
    val source    = await(sources.findByIdInternal(id)).getOrElse(fail("no source"))
    val (rows, _) = await(engine.loadRowsWithStats(source, sources))
    rows.flatMap(_.keySet).toSet
  }

  private def threeWays(id: DataSourceId, expected: Set[String]): Unit = {
    val preview = previewRows(id)
    withClue("preview: ")(columns(preview) shouldBe expected)
    withClue("schema: ")(schemaNames(id) shouldBe expected)
    withClue("run: ")(runColumns(id) shouldBe expected)
    preview.flatMap(_.fields.values).collect { case o: JsObject => o } shouldBe empty
  }

  /** Create's `fetchError` and `/infer` carry one text; the preview (a `422`) and a run carry the same text behind the source's name. The text
   *  comes back. The source reads one object, or the prefix `p/` that holds it. */
  private def refusedEverywhere(name: String, body: String, objectMatch: Option[String] = None): String = {
    val key       = if (objectMatch.isEmpty) "d/data.json" else "p/"
    serveFile(if (objectMatch.isEmpty) key else "p/data.json", body)
    val response  = create(name, key, objectMatch).fold(err => fail(s"create failed: ${err.message}"), identity)
    val id        = DataSourceId(response.source.id)
    val inferred  = inferWith(configJson(key, objectMatch, None, None)).swap.getOrElse(fail("inference was not refused")).message
    val refused   = await(service.preview(id, user)).swap.getOrElse(fail("the preview was not refused"))
    val runFailed = intercept[SourceReadLimitException](runColumns(id)).getMessage
    val named     = s"""Source "$name": $inferred"""
    response.fetchError shouldBe Some(inferred)
    refused shouldBe a[ServiceError.UnprocessableEntity]
    (refused.message, runFailed) shouldBe ((named, named))
    inferred should not include "root selector"
    inferred
  }

  "a single nested JSON file" should {
    "preview the columns its schema and a run have" in {
      threeWays(singleSource("one-json", "d/data.json", array((1 to 3).map(nestedRow))), NestedColumns)
    }

    "preview the columns its schema and a run have as NDJSON" in {
      threeWays(singleSource("one-ndjson", "d/data.ndjson", (1 to 3).map(nestedRow).mkString("\n")), NestedColumns)
    }

    "keep an array as the value of its own column" in {
      val id = singleSource("one-array", "d/data.json", """[{"id":1,"a":{"tags":["x","y"]}}]""")
      threeWays(id, Set("a.tags", "id"))
      previewRows(id).head.fields("a.tags") shouldBe JsArray(JsString("x"), JsString("y"))
    }

    "show at most 10 rows" in {
      val id = singleSource("one-long", "d/data.json", array((1 to 20).map(nestedRow)))
      previewRows(id).map(_.fields("id")) shouldBe (1 to 10).map(JsNumber(_)).toVector
    }

    "say a file is truncated only when it holds more rows than shown" in {
      serveFile("d/data.json", array((1 to 11).map(nestedRow)))
      preview("d/data.json", None).toOption.get.truncated shouldBe true
      serveFile("d/data.json", array((1 to 10).map(nestedRow)))
      preview("d/data.json", None).toOption.get.truncated shouldBe false
    }

    "keep a map over the whole window as one column, though the shown rows alone look like a struct" in {
      val rows = (1 to 10).map(i => s"""{"id":$i,"tags":{"a":1,"b":2}}""") ++ (11 to 100).map(i => s"""{"id":$i,"tags":{"k$i":1}}""")
      val id   = singleSource("one-map", "d/data.json", array(rows))
      threeWays(id, Set("id", "tags"))
      previewRows(id).head.fields("tags") shouldBe JsString("""{"a":1,"b":2}""")
    }

    "show a column that starts after the shown rows, as null" in {
      val rows = (1 to 10).map(i => s"""{"id":$i,"address":{"city":"Oslo"}}""") ++
        (11 to 20).map(i => s"""{"id":$i,"address":{"city":"Oslo","zip":"0150"}}""")
      val id = singleSource("one-late", "d/data.json", array(rows))
      threeWays(id, Set("address.city", "address.zip", "id"))
      val shown = previewRows(id)
      shown should have size 10
      // HEL-2285: in the schema's order, the null column in its place and not at the end.
      shown.head.fields.keys.toVector shouldBe Vector("address.city", "address.zip", "id")
      shown.head.fields("address.zip") shouldBe JsNull
      shown.head.fields("address.city") shouldBe JsString("Oslo")
    }
  }

  "a source of many objects" should {
    "preview a prefix source's columns as its schema and a run have them" in {
      serveFile("p/data.json", array((1 to 3).map(nestedRow)))
      threeWays(created("many-prefix"), NestedColumns)
    }

    "preview a pattern source's columns as its schema and a run have them" in {
      serveFile("p/data.json", array((1 to 3).map(nestedRow)))
      threeWays(created("many-glob", "p/*.json", Some("glob")), NestedColumns)
    }

    "preview a newest-file source's columns as its schema and a run have them" in {
      serveFile("p/data.json", array((1 to 3).map(nestedRow)))
      threeWays(created("many-newest", refreshMode = Some("newest")), NestedColumns)
    }
  }

  "a single file over a limit" should {
    val names = SameHashNames.sameHash(9)

    "be refused on every path for nine nested names of one hash code, quoting none" in {
      val row  = JsObject("id" -> JsNumber(1), "o" -> SameHashNames.obj(names)).compactPrint
      val text = refusedEverywhere("limit-hash", array(Seq(row)))
      text shouldBe SourceReadLimits.HeaderSameHashMessage
      names.filter(text.contains(_)) shouldBe empty
    }

    "be refused when those names are spread over rows past row 100, as one object and through a prefix" in {
      // `s` is in every one of these rows, so `o` is a struct and each name under it is a column.
      val late = names.zipWithIndex.map { case (n, i) => JsObject("id" -> JsNumber(101 + i), "o" -> SameHashNames.obj(Seq("s", n))).compactPrint }
      val body = array((1 to 100).map(i => s"""{"id":$i}""") ++ late)
      refusedEverywhere("limit-hash-late", body) shouldBe SourceReadLimits.HeaderSameHashMessage
      refusedEverywhere("limit-hash-prefix", body, Some("prefix")) shouldBe SourceReadLimits.HeaderSameHashMessage
    }

    "be refused on every path for nested names that are too long, as one object and through a prefix" in {
      val parent = "p" * 100000
      val row    = JsObject(parent -> SameHashNames.obj((1 to 100).map(i => s"child$i"))).compactPrint
      val text   = refusedEverywhere("limit-long", array(Seq(row)))
      text shouldBe FileSourceMessages.NamesTooLongMessage
      text should not include "child1"
      refusedEverywhere("limit-long-prefix", array(Seq(row)), Some("prefix")) shouldBe text
    }

    "be refused for its JSON values before anything is flattened" in {
      // The same nine names are in the file: the value limit answering instead of the name limit shows the file was never classified.
      val many = Vector.fill(SourceReadLimits.MaxJsonValues.toInt)("0").mkString("[", ",", "]")
      val body = s"""[{"o":${SameHashNames.obj(names).compactPrint},"many":$many}]"""
      serveFile("d/data.json", body)
      val id       = DataSourceId(create("limit-values", "d/data.json", None).fold(err => fail(err.message), identity).source.id)
      val inferred = inferWith(configJson("d/data.json", None, None, None)).swap.getOrElse(fail("inference was not refused")).message
      await(service.preview(id, user)).swap.map(_.message) shouldBe Right(s"""Source "limit-values": $inferred""")
      inferred should include(s"${SourceReadLimits.MaxJsonValues} JSON values")
    }
  }
}

class S3ObjectPreviewColumnsSpec extends AnyWordSpec with S3ObjectSourceFixture with ObjectPreviewColumnsBehaviours with ObjectRowWindowBehaviours

class GcsObjectPreviewColumnsSpec extends AnyWordSpec with GcsObjectSourceFixture with ObjectPreviewColumnsBehaviours with ObjectRowWindowBehaviours
