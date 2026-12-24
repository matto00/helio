package com.helio.api.protocols

import com.helio.api.protocols.sources.{DataSourceResponse, DataSourcesResponse}
import com.helio.domain.model.{DataSourceId, PipelineId}
import com.helio.testsupport.{JsonSchemaValidation, PagingRunHarness, StoredColumns}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1012, the server half of the row-cap wire seam. The run-history record of a run truncated at an overridden cap and the source list
 *  carrying `rowCap` and `maxResponseBytes` are what the REAL services write through the same formatters the routes use, normalised (ids to
 *  placeholders, instants to one fixed instant). The committed copies under `shared-test-fixtures/row-cap/` must equal them byte for byte and
 *  validate against their schemas; helio-mcp (`rowCapSeam.test.ts`) reads the same files through its types. Regenerate with
 *  `HEL1012_WRITE_FIXTURE=1 sbt "testOnly *RowCapSeamSpec"`. */
class RowCapSeamSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val dir     = Paths.get("../shared-test-fixtures/row-cap")
  private val instant = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z".r

  extraBodies.put("/rows1500", _ => objs(1 to 1500))

  private def normalise(raw: JsValue, ids: Seq[(String, String)]): JsValue = {
    def str(s: String): String = instant.replaceAllIn(ids.foldLeft(s) { case (acc, (id, ph)) => acc.replace(id, ph) }, "2026-01-01T00:00:00Z")
    def walk(v: JsValue): JsValue = v match {
      case JsString(s) => JsString(str(s))
      case JsObject(f) => JsObject(f.map { case (k, x) => str(k) -> walk(x) })
      case JsArray(e)  => JsArray(e.map(walk))
      case other       => other
    }
    walk(raw)
  }

  private def errors(schemaPath: String, doc: JsValue): Vector[String] = {
    val schema = JsonSchemaValidation.compile(schemaPath)
    val docs = doc match {
      case JsObject(f) if f.contains("items") => f("items").asInstanceOf[JsArray].elements
      case other                              => Vector(other)
    }
    docs.flatMap(d => JsonSchemaValidation.validationErrors(schema, d.compactPrint))
  }

  private def fixture(name: String, schemaPath: String, produced: JsValue, ids: Seq[(String, String)]): JsValue = {
    val norm = normalise(produced, ids)
    val path = dir.resolve(name)
    if (sys.env.contains("HEL1012_WRITE_FIXTURE")) { Files.createDirectories(dir); Files.writeString(path, norm.prettyPrint + "\n") }
    val fx = Files.readString(path).parseJson
    withClue(s"fixture $name differs from what the real services write: ")(fx shouldBe norm)
    withClue(s"fixture $name vs $schemaPath: ")(errors(schemaPath, fx) shouldBe empty)
    withClue(s"raw $name vs $schemaPath: ")(errors(schemaPath, produced) shouldBe empty)
    fx
  }

  private def list(ds: DataSourceId): JsValue =
    DataSourcesResponse(Vector(await(StoredColumns.attach(dataSourceRepo, await(dataSourceRepo.findByIdInternal(ds)))).map(d => DataSourceResponse.fromDomain(d, d.inferredSchema)).get)).toJson

  "the row-cap wire (server half)" should {
    "write the run-history record of a run truncated at an overridden cap, equal to the committed fixture" in {
      val (pid, _) = seedWith("/rows1500", None, None, ""","rowCap":1200""")
      run(pid)
      val fx = fixture("run-history-row-cap.json", "pipelines/pipeline-run-record.schema.json", historyJson(pid),
        Seq(pid.value -> "{{PIPELINE_1}}", historyJson(pid).fields("id").asInstanceOf[JsString].value -> "{{RUN_1}}")).asJsObject
      fx.fields("truncation").asJsObject.fields("reads").asInstanceOf[JsArray].elements.head.asJsObject.fields("rowCap") shouldBe JsNumber(1200)
    }

    "write a source list carrying rowCap and maxResponseBytes, equal to the committed fixture" in {
      val (_, ds) = seedWith("/rows1500", None, None, ""","rowCap":2000,"maxResponseBytes":10485760""")
      val fx = fixture("source-list-row-cap.json", "sources/data-source.schema.json", list(ds), Seq(ds.value -> "{{SOURCE_1}}")).asJsObject
      val config = fx.fields("items").asInstanceOf[JsArray].elements.head.asJsObject.fields("config").asJsObject
      config.fields("rowCap") shouldBe JsNumber(2000)
      config.fields("maxResponseBytes") shouldBe JsNumber(10485760)
    }
  }
}
