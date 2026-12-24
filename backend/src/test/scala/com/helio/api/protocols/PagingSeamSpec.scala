package com.helio.api.protocols

import com.helio.api.protocols.sources.{DataSourceResponse, DataSourcesResponse}
import com.helio.domain.model.{DataSourceId, PipelineId}
import com.helio.testsupport.{JsonSchemaValidation, PagingRunHarness, StoredColumns}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1901 task 4.5, the server half of the paging wire seam. The run-history record of a clamped and of a
 *  missing-path run, and the source list carrying (and not carrying) a warning, are what the REAL services write
 *  through the same formatters the routes use, normalised (generated ids to placeholders, instants to one fixed
 *  instant). The committed copies under `shared-test-fixtures/paging/` must equal them byte for byte and validate
 *  against their schemas; the web client (`pagingFixtures.test.ts`) parses the same files. Regenerate with
 *  `HEL1901_WRITE_FIXTURE=1 sbt "testOnly *PagingSeamSpec"`. */
class PagingSeamSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val dir     = Paths.get("../shared-test-fixtures/paging")
  private val instant = "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z".r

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

  /** A list body (`{items: [...]}`) is validated item by item, the schema being the single-source one. */
  private def errors(schemaPath: String, doc: JsValue): Vector[String] = {
    val schema = JsonSchemaValidation.compile(schemaPath)
    val docs = doc match {
      case JsObject(f) if f.contains("items") => f("items").asInstanceOf[JsArray].elements
      case other                              => Vector(other)
    }
    docs.flatMap(d => JsonSchemaValidation.validationErrors(schema, d.compactPrint))
  }

  private def check(name: String, schemaPath: String, produced: JsValue): Unit =
    withClue(s"$name raw vs $schemaPath: ")(errors(schemaPath, produced) shouldBe empty)

  private def fixture(name: String, schemaPath: String, produced: JsValue, ids: Seq[(String, String)]): JsValue = {
    val norm = normalise(produced, ids)
    val path = dir.resolve(name)
    if (sys.env.contains("HEL1901_WRITE_FIXTURE")) { Files.createDirectories(dir); Files.writeString(path, norm.prettyPrint + "\n") }
    val fx = Files.readString(path).parseJson
    withClue(s"fixture $name differs from what the real services write: ")(fx shouldBe norm)
    withClue(s"fixture $name vs $schemaPath: ")(errors(schemaPath, fx) shouldBe empty)
    fx
  }

  private def history(pid: PipelineId): JsValue = historyJson(pid)
  private def runIds(pid: PipelineId): Seq[(String, String)] =
    Seq(pid.value -> "{{PIPELINE_1}}", historyJson(pid).fields("id").asInstanceOf[JsString].value -> "{{RUN_1}}")
  private def list(ds: DataSourceId): JsValue =
    DataSourcesResponse(Vector(await(StoredColumns.attach(dataSourceRepo, await(dataSourceRepo.findByIdInternal(ds)))).map(d => DataSourceResponse.fromDomain(d, d.inferredSchema)).get)).toJson

  private val runSchema = "pipelines/pipeline-run-record.schema.json"
  private val srcSchema = "sources/data-source.schema.json"

  "the paging wire (server half)" should {
    "write the run-history record of a clamped run, equal to the committed fixture" in {
      val (pid, _) = seed("/clamp", pageClamp)
      run(pid)
      val fx = fixture("run-history-clamped.json", runSchema, history(pid), runIds(pid)).asJsObject
      fx.fields("truncation").asJsObject.fields("pagingStops").asInstanceOf[JsArray].elements should have size 1
    }

    "write the run-history record of a missing-path run, equal to the committed fixture" in {
      val (pid, _) = seed("/curmiss", cursorPath, Some("data"))
      run(pid)
      fixture("run-history-path-missing.json", runSchema, history(pid), runIds(pid))
    }

    "write the run-history record of a run with no early stop, with an empty pagingStops" in {
      val (pid, _) = seed("/fits", pageClamp)
      run(pid)
      val fx = fixture("run-history-clean.json", runSchema, history(pid), runIds(pid)).asJsObject
      fx.fields("truncation").asJsObject.fields("pagingStops") shouldBe JsArray()
    }

    "serve each seeded run's record by id equal to the same committed fixtures, whole value" in {
      val cases = Seq(
        ("run-history-clamped.json", "/clamp", pageClamp, None),
        ("run-history-path-missing.json", "/curmiss", cursorPath, Some("data")),
        ("run-history-clean.json", "/fits", pageClamp, None)
      )
      cases.foreach { case (name, endpoint, paging, selector) =>
        val (pid, _) = seed(endpoint, paging, selector)
        val result   = run(pid)
        val byId     = recordJson(pid, result.runId.get)
        byId shouldBe historyJson(pid)
        val ids = Seq(pid.value -> "{{PIPELINE_1}}", result.runId.get -> "{{RUN_1}}")
        val fx  = Files.readString(dir.resolve(name)).parseJson
        withClue(s"by-id record for $name differs from the committed fixture: ")(normalise(byId, ids) shouldBe fx)
        withClue(s"by-id record for $name vs $runSchema: ")(errors(runSchema, byId) shouldBe empty)
      }
    }

    "write a source list carrying the warning of a clamped source, equal to the committed fixture" in {
      val (pid, ds) = seed("/clamp", pageClamp)
      run(pid)
      sourceJsonWhen(ds)(withWarning)
      check("source-list-warning.json", srcSchema, list(ds))
      fixture("source-list-warning.json", srcSchema, list(ds), Seq(ds.value -> "{{SOURCE_1}}"))
    }

    "write a source list with no warning key for a source that did not stop early" in {
      val (pid, ds) = seed("/fits", pageClamp)
      run(pid)
      Thread.sleep(500)
      val fx = fixture("source-list-clean.json", srcSchema, list(ds), Seq(ds.value -> "{{SOURCE_1}}"))
      fx.asJsObject.fields("items").asInstanceOf[JsArray].elements.head.asJsObject.fields.keySet should not contain "pagingWarning"
    }
  }
}
