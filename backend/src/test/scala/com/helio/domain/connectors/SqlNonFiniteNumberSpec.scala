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
import org.postgresql.PGResultSetMetaData

import java.nio.file.Paths
import java.sql.DriverManager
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

  "a SQL read of whole numbers" should {
    // The binary forms of the last int4 and int8 values are all printable characters.
    val int4 = Seq(Int.MinValue.toLong, 0L, Int.MaxValue.toLong, 0x31452B39L)
    val int8 = Seq(Long.MinValue, 0L, Long.MaxValue, 0x31452B3939393939L)
    val query = int4.indices
      .map(i => s"($i, '${Seq(Short.MinValue, 0, Short.MaxValue, 12613)(i)}'::int2, '${int4(i)}'::int4, '${int8(i)}'::int8, '${Seq(0L, 1L, 4294967295L, 2L)(i)}'::oid)")
      .mkString("select * from (values ", ", ", ") as t(id, a, b, c, d) order by id")
    val expected = int4.indices.map(i => Vector[Long](Seq(-32768L, 0L, 32767L, 12613L)(i), int4(i), int8(i), Seq(0L, 1L, 4294967295L, 2L)(i)))

    "give every value as it is, before and after the driver turns to binary transfer" in {
      val config = SqlReadMeasure.configFor(pg.getPort, query)
      val conn   = DriverManager.getConnection(s"jdbc:postgresql://localhost:${pg.getPort}/postgres", "postgres", "postgres")
      try {
        conn.setAutoCommit(false)
        val formats = (1 to 12).map { _ =>
          var format = -1
          val rows = SqlRowReader.read(conn, config, 10, SqlReadCaps.default,
            hooks = SqlRowReader.Hooks(columns = meta => format = meta.asInstanceOf[PGResultSetMetaData].getFormat(3)))
          rows.map(row => Vector("a", "b", "c", "d").map(k => row(k).asInstanceOf[JsNumber].value.toLongExact)) shouldBe expected
          format
        }
        (formats.head, formats.last) shouldBe ((0, 1))
      } finally conn.close()
    }
  }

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
