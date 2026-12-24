package com.helio.api.protocols

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.DataSourceResponse
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.testsupport.JsonSchemaValidation
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import java.time.Instant

/** HEL-1940, the server half of the source-list `inferredSchema` wire seam. `GET /api/data-sources` completes with
 *  `PagedResult(items.map(DataSourceResponse.fromDomain), total, offset, limit)` (`DataSourceRoutes`), serialised by
 *  `PaginationProtocol`'s paged format; this spec builds that exact body, with sources whose inferred schema is
 *  NON-empty (and one whose is empty), and compares it, as parsed JSON, with the committed fixture
 *  `shared-test-fixtures/data-sources/source-list-inferred-schema.json`, which helio-mcp reads (`inferredSchemaSeam.test.ts`)
 *  to pin how `get_workspace_context` reads a listed source's `inferredSchema` (a plain array, not the create envelope's
 *  `{fields}`). Regenerate with `HEL1940_WRITE_FIXTURE=1 sbt "testOnly *InferredSchemaSeamSpec"`, then `npx prettier --write` the
 *  file (the repo format check formats it; the comparison is of parsed JSON, so layout does not matter). */
class InferredSchemaSeamSpec extends AnyWordSpec with Matchers with JsonProtocols {

  private val path    = Paths.get("../shared-test-fixtures/data-sources/source-list-inferred-schema.json")
  private val instant = Instant.parse("2026-01-01T00:00:00Z")
  private val owner   = UserId("00000000-0000-0000-0000-000000000001")
  private val ids = Seq(
    "00000000-0000-0000-0000-0000000000a1" -> "{{SOURCE_1}}",
    "00000000-0000-0000-0000-0000000000a2" -> "{{SOURCE_2}}",
    "00000000-0000-0000-0000-0000000000a3" -> "{{SOURCE_3}}",
    "00000000-0000-0000-0000-0000000000a4" -> "{{SOURCE_4}}"
  )

  private def sid(n: Int): DataSourceId = DataSourceId(ids(n - 1)._1)

  private val sources: Vector[DataSource] = Vector(
    CsvSource(
      sid(1), "sales", owner, instant, instant, CsvSourceConfig("csv/a1.csv"),
      inferredSchema = Vector(SchemaField("region", "string"), SchemaField("units", "integer"), SchemaField("price", "float"))
    ),
    DatasetSource(
      sid(2), "targets", owner, instant, instant,
      inferredSchema = Vector(SchemaField("quarter", "string"), SchemaField("goal", "integer"))
    ),
    TextSource(
      sid(3), "notes", owner, instant, instant, TextSourceConfig("text/a3.txt", None),
      inferredSchema = Vector(SchemaField("content", "string-body"), SchemaField("filename", "string"), SchemaField("sizeBytes", "integer"))
    ),
    DatasetSource(sid(4), "unset", owner, instant, instant)
  )

  /** The route's body: the paged format, never a bare `{items}` wrapper. */
  private def produced: JsValue = {
    val page: PagedResult[DataSourceResponse] =
      PagedResult(sources.map(ds => DataSourceResponse.fromDomain(ds, ds.inferredSchema)), sources.size, 0, 50)
    val raw = page.toJson.compactPrint
    ids.foldLeft(raw) { case (acc, (id, placeholder)) => acc.replace(id, placeholder) }.parseJson
  }

  "the source-list inferredSchema wire (server half)" should {
    "write the list body the route writes, equal to the committed fixture" in {
      if (sys.env.contains("HEL1940_WRITE_FIXTURE")) {
        Files.createDirectories(path.getParent)
        Files.writeString(path, produced.prettyPrint + "\n")
      }
      val fx = Files.readString(path).parseJson.asJsObject
      withClue("fixture differs from what the real formatters write: ")(fx shouldBe produced)
      fx.fields.keySet shouldBe Set("items", "total", "offset", "limit")
    }

    "carry every listed inferredSchema as a plain array, non-empty for the sources that have fields" in {
      val items = produced.asJsObject.fields("items").asInstanceOf[JsArray].elements.map(_.asJsObject)
      items.foreach(_.fields("inferredSchema") shouldBe a[JsArray])
      items.map(_.fields("inferredSchema").asInstanceOf[JsArray].elements.size) shouldBe Vector(3, 2, 3, 0)
    }

    "validate every listed item against the data-source schema" in {
      val schema = JsonSchemaValidation.compile("sources/data-source.schema.json")
      val items  = Files.readString(path).parseJson.asJsObject.fields("items").asInstanceOf[JsArray].elements
      items.foreach { item =>
        // Placeholder ids are not uuids; swap them back for the format check only.
        val real = ids.foldLeft(item.compactPrint) { case (acc, (id, ph)) => acc.replace(ph, id) }
        withClue(s"$real: ")(JsonSchemaValidation.validationErrors(schema, real) shouldBe empty)
      }
    }
  }
}
