package com.helio.domain.connectors

import com.helio.domain.engine.{InProcessPipelineEngine, PipelineRowJson}
import com.helio.domain.model._
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.Paths
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** A float or numeric value that is not a finite number is read as null, and preview, schema detection and a run agree on it (HEL-2328). */
class SqlNonFiniteNumberSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres = _
  private val registry = new SqlPoolRegistry()
  private val engine   = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), sqlIsBlocked = SqlReadMeasure.admitLocalhost)

  override def beforeAll(): Unit = pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
  override def afterAll(): Unit  = pg.close()

  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  private val odd =
    (for {
      column <- Seq("float4", "float8", "numeric")
      value  <- Seq("NaN", "Infinity", "-Infinity")
    } yield (value, column)) :+ (("1e400", "numeric")) // finite in PostgreSQL, too large for a double

  "a SQL read" should {
    odd.foreach { case (value, column) =>
      s"read $value in a $column column as null in preview, schema and run, keeping the ordinary numbers" in {
        val query = s"select * from (values (1, 1.5::$column), (2, '$value'::$column), (3, -2.25::$column)) as t(id, v) order by id"
        val source = SqlSource(DataSourceId("ds-odd"), "odd", UserId("u"), Instant.now(), Instant.now(), SqlReadMeasure.configFor(pg.getPort, query))
        val expected = Seq(
          Map[String, JsValue]("id" -> JsNumber(1), "v" -> JsNumber(1.5)),
          Map[String, JsValue]("id" -> JsNumber(2), "v" -> JsNull),
          Map[String, JsValue]("id" -> JsNumber(3), "v" -> JsNumber(-2.25))
        )

        await(SqlConnectorDriver.executePooled(source, 10, isBlocked = SqlReadMeasure.admitLocalhost, registry = registry)) shouldBe Right(expected)

        val Right(schema) = await(SqlConnectorDriver.inferSchemaPooled(source, isBlocked = SqlReadMeasure.admitLocalhost, registry = registry))
        schema.fields.find(_.name == "v").map(f => (f.dataType, f.nullable)) shouldBe Some((DataFieldType.FloatType, true))

        val (rows, _) = await(engine.loadRowsWithStats(source, null))
        rows.map(_.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) }) shouldBe expected
      }
    }
  }
}
