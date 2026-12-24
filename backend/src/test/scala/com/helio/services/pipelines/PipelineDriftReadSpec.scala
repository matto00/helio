package com.helio.services.pipelines

import com.helio.api.routes.pipelines.{PipelineApplyProposalSpecBase, WideSchemaReadFixture}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{DataSourceId, PipelineId, PipelineSchemaDrift, SchemaDrift, UserId}
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.testsupport.TestSchemaUnits
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2239 D4 (task 2.4c): the drift compared in SQL, pinned to `PipelineSchemaDrift.diff` of the parsed lists, in both of its modes: by position in the
 *  list the request holds (an open unit) and by name (no unit, or a source written since the list was read). */
class PipelineDriftReadSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture {

  override protected val userId = "00000000-0000-0000-0000-00000000239d"

  private lazy val sources   = new DataSourceRepository(systemDb)(system.dispatcher)
  private lazy val pipelines = new PipelineRepository(systemDb, sources)(system.dispatcher)
  private lazy val reads     = new PipelineDriftRead(pipelines)(system.dispatcher)

  private var source   = ""
  private var pipeline = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    source = seedStoredSchemaSource("drift-source", 1)
    pipeline = seedChain(userId, "drift-pipe", source, Vector.empty)._1
  }

  private def column(name: String, kind: String, extra: String = "") = s"""{"name":${JsString(name).compactPrint},"type":"$kind"$extra}"""
  private def list(columns: String*) = columns.mkString("[", ",", "]")

  private val cases: Seq[(String, String, String)] = Seq(
    ("identical", list(column("a", "integer"), column("b", "string")), list(column("a", "integer"), column("b", "string"))),
    ("reordered", list(column("a", "integer"), column("b", "string")), list(column("b", "string"), column("a", "integer"))),
    ("added, removed and retyped", list(column("a", "integer"), column("b", "string"), column("c", "boolean")),
      list(column("a", "string"), column("c", "boolean"), column("d", "float"), column("Z", "integer"))),
    ("the last entry of a name wins", list(column("a", "string"), column("a", "integer")), list(column("a", "integer"), column("a", "string"))),
    ("legacy and unknown types", list(column("a", "number"), column("b", "date"), column("c", "no-such-type")),
      list(column("a", "float"), column("b", "timestamp"), column("c", "string"), column("d", "long"))),
    ("nullable alone is no drift", list(column("a", "integer", ""","nullable":true""")), list(column("a", "integer", ""","nullable":false"""))),
    ("an empty baseline", "[]", list(column("b", "string"), column("a", "integer"))),
    ("an empty current list", list(column("b", "string"), column("a", "integer")), "[]"),
    ("case and non-ASCII names", list(column("A", "integer"), column("é", "string"), column("😀", "string")), list(column("a", "integer"), column("e", "string")))
  )

  private def parsed(json: String): Vector[SchemaField] = json.parseJson.convertTo[Vector[SchemaField]]

  /** As the response shows a drift: names and types. */
  private def shown(drift: Option[SchemaDrift]): Option[SchemaDrift] =
    drift.map(d => d.copy(addedColumns = d.addedColumns.map(_.copy(nullable = None)), removedColumns = d.removedColumns.map(_.copy(nullable = None))))

  private def store(baseline: String, current: String): Unit = {
    setBaseline(pipeline, baseline)
    await(systemDb.withSystemContext(sqlu"UPDATE data_sources SET inferred_schema = $current::jsonb, updated_at = clock_timestamp() WHERE id = $source"))
    ()
  }

  private def held(): (Vector[SchemaField], Option[String]) = {
    val id      = DataSourceId(source)
    val columns = await(sources.readStoredSchemaColumn(id, SchemaScope.Internal)).getOrElse(Vector.empty)
    (columns, await(sources.storedSchemaSizes(Set(id), SchemaScope.Internal)).get(id).map(_.version))
  }

  private def drift(current: Vector[SchemaField], version: Option[String], unit: SchemaUnit, from: String = source): Option[SchemaDrift] =
    Await.result(reads.drift(PipelineId(pipeline), Some(DataSourceId(from)), UserId(userId), current, version, unit), 30.seconds)
      .fold(e => fail(e.message), identity)

  private def openUnit(): SchemaUnit = {
    val unit = TestSchemaUnits.unit()
    Await.result(unit.open()(system.dispatcher), 5.seconds) shouldBe Right(())
    unit
  }

  "the drift compared in the database" should {
    cases.foreach { case (name, baseline, current) =>
      s"equal the diff of the parsed lists: $name" in {
        store(baseline, current)
        val (columns, version) = held()
        val expected = shown(PipelineSchemaDrift.diff(Some(parsed(baseline)), parsed(current)))
        shown(drift(columns, version, TestSchemaUnits.unit())) shouldBe expected // by name
        val unit = openUnit()
        shown(drift(columns, version, unit)) shouldBe expected // by position
        unit.close()
      }
    }

    "compare the newer version by name when the source was written since its list was read" in {
      store(list(column("a", "integer")), list(column("a", "integer"), column("b", "string")))
      val (columns, version) = held()
      store(list(column("a", "integer")), list(column("c", "boolean"), column("a", "string")))
      val unit = openUnit()
      shown(drift(columns, version, unit)) shouldBe
        shown(PipelineSchemaDrift.diff(Some(parsed(list(column("a", "integer")))), parsed(list(column("c", "boolean"), column("a", "string")))))
      unit.close()
    }

    "report every baseline column removed for a source the owner does not see" in {
      store(list(column("a", "integer")), list(column("a", "integer")))
      drift(Vector.empty, None, TestSchemaUnits.unit(), from = otherUserSourceId) shouldBe
        PipelineSchemaDrift.diff(Some(parsed(list(column("a", "integer")))), Vector.empty)
    }
  }
}
