package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, UserId}
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.postgresql.PGResultSetMetaData
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.sql.DriverManager
import java.time.Instant
import java.util.Properties
import scala.util.Try

/** HEL-2279 D4: which PostgreSQL columns can be a cursor, as a sync's own read answers it on a pooled connection. */
class SqlSyncCursorTypeSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private val registry = new SqlPoolRegistry()

  private val Whole       = "number whole"
  private val Decimal     = "number"
  private val Day         = "date"
  private val Timestamp   = "timestamp"
  private val TimestampTz = "timestamptz"
  private val Refused     = "refused"

  private val stamps: Vector[(String, String, String)] =
    Vector("timestamp" -> Timestamp, "timestamptz" -> TimestampTz).flatMap { case (kind, answer) =>
      (kind, "'2026-01-01 10:00:00'", answer) +: (0 to 6).toVector.map(p => (s"$kind($p)", "'2026-01-01 10:00:00'", answer))
    }

  /** Column type, value, answer. */
  private val plain: Vector[(String, String, String)] = Vector(
    ("int2", "1", Whole), ("int4", "1", Whole), ("int8", "1", Whole), ("smallserial", "1", Whole), ("serial", "1", Whole),
    ("bigserial", "1", Whole), ("numeric", "1.5", Decimal), ("numeric(10,2)", "1.5", Decimal), ("numeric(38,0)", "1", Decimal),
    ("date", "'2026-01-01'", Day)) ++ stamps // the test server has no negative numeric scale

  private val domained: Vector[(String, String, String)] = Vector(
    ("int2", "1", Whole), ("int4", "1", Whole), ("int8", "1", Whole), ("numeric", "1.5", Decimal), ("numeric(10,2)", "1.5", Decimal),
    ("date", "'2026-01-01'", Day), ("timestamp", "'2026-01-01 10:00:00'", Timestamp), ("timestamp(0)", "'2026-01-01 10:00:00'", Timestamp),
    ("timestamptz", "'2026-01-01 10:00:00'", TimestampTz), ("timestamptz(3)", "'2026-01-01 10:00:00'", TimestampTz))

  private val others: Vector[(String, String, String)] = Vector(
    ("oid", "'1'", Refused), ("money", "'1'", Refused), ("float4", "1", Refused), ("float8", "1", Refused), ("bool", "true", Refused),
    ("text", "'a'", Refused), ("varchar(10)", "'a'", Refused), ("uuid", "'00000000-0000-0000-0000-000000000000'", Refused),
    ("time", "'10:00'", Refused), ("timetz", "'10:00+00'", Refused), ("interval", "'1 day'", Refused), ("xid", "'1'", Refused))

  /** Label, type of the table's column, value, answer. */
  private val columns: Vector[(String, String, String, String)] =
    (plain ++ others).map { case (kind, value, answer) => (kind, kind, value, answer) } ++
      domained.zipWithIndex.map { case ((kind, value, answer), i) => (s"domain over $kind", s"d$i", value, answer) }

  private val expressions: Vector[(String, String)] = Vector(
    "1" -> Whole, "c1 + c1" -> Whole, "c2::int8" -> Whole, "c1::int2" -> Whole, "c6::numeric(12,3)" -> Decimal, "max(c1)" -> Whole,
    "count(*)" -> Whole, "sum(c1)" -> Whole, "sum(c2)" -> Decimal, "avg(c1)" -> Decimal, "c9 + 1" -> Day, "max(c10)" -> Timestamp,
    "min(c18)" -> TimestampTz, "now()::timestamp(2)" -> Timestamp, "now()" -> TimestampTz, "date_trunc('day', c10)" -> Timestamp,
    "date_trunc('day', c18)" -> TimestampTz, "c1::oid" -> Refused, "c1::text" -> Refused, "c1::float8" -> Refused)

  /** Label, query with the cursor column `c`, answer. */
  private lazy val cases: Vector[(String, String, String)] =
    columns.zipWithIndex.map { case ((label, _, _, answer), i) => (label, s"select c$i as c from t", answer) } ++
      expressions.map { case (expression, answer) => (expression, s"select $expression as c from t", answer) }

  private def exec(statements: String*): Unit = {
    val conn = DriverManager.getConnection(s"jdbc:postgresql://localhost:${pg.getPort}/postgres", "postgres", "postgres")
    try statements.foreach(sql => conn.createStatement().execute(sql))
    finally conn.close()
  }

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    exec(domained.zipWithIndex.map { case ((kind, _, _), i) => s"create domain d$i as $kind" }: _*)
    exec(
      columns.zipWithIndex.map { case ((_, kind, _, _), i) => s"c$i $kind" }.mkString("create table t (", ", ", ")"),
      columns.zipWithIndex.map { case ((_, _, value, _), _) => value }.mkString("insert into t values (", ", ", ")"),
      "create role reader login password 'reader'",
      "grant select on t to reader")
  }

  override def afterAll(): Unit = pg.close()

  private def answer(query: String, user: String): String = {
    val config = SqlReadMeasure.configFor(pg.getPort, query).copy(user = user, password = user, cursorColumn = Some("c"))
    val source = SqlSource(DataSourceId("ds-types"), "types", UserId("u"), Instant.now(), Instant.now(), config)
    Try(SqlSyncRead(source, None, 10, host => Try(InetAddress.getAllByName(host)), SqlReadMeasure.admitLocalhost, registry,
      SqlReadCaps.default, null)).fold(
      {
        case SqlSyncRefusal(message) if message == SqlSyncMessages.typeNotAllowed("c") => Refused
        case failure                                                                  => failure.toString
      },
      result => said(result.column))
  }

  private def said(column: SqlCursorColumn): String = column.cursorClass.wire + (if (column.integer) " whole" else "")

  /** What each query's column is told to be, and the format it arrived in, on a connection with this `prepareThreshold`. */
  private def told(prepareThreshold: String): Vector[(String, String, Int)] = {
    val props = new Properties()
    Vector("user" -> "postgres", "password" -> "postgres", "prepareThreshold" -> prepareThreshold).foreach {
      case (key, value) => props.setProperty(key, value)
    }
    val conn = DriverManager.getConnection(s"jdbc:postgresql://localhost:${pg.getPort}/postgres", props)
    try
      cases.map { case (label, query, _) =>
        val meta = conn.prepareStatement(query).executeQuery().getMetaData
        (label, SqlCursorColumn.at("postgresql", meta, 1).fold(Refused)(said), meta.asInstanceOf[PGResultSetMetaData].getFormat(1))
      }
    finally conn.close()
  }

  "a sync's cursor column" should {
    // Eight reads of one query: the driver turns to binary transfer after the fifth on a connection.
    "be accepted or refused by its type, the same on every read" in {
      val found = cases.map { case (label, query, _) => label -> Vector.fill(8)(answer(query, "postgres")).distinct.mkString(" | ") }
      found shouldBe cases.map { case (label, _, expected) => label -> expected }
    }

    "be told alike in text and in binary form" in {
      val expected       = cases.map { case (label, _, answer) => label -> answer }
      val (text, binary) = (told("0"), told("-1"))
      text.map(t => t._1 -> t._2) shouldBe expected
      binary.map(b => b._1 -> b._2) shouldBe expected
      text.map(_._3).distinct shouldBe Vector(0)
      binary.filter(_._2 != Refused).map(_._3).distinct shouldBe Vector(1)
    }

    // A role that may not read `pg_attribute`: a read that asks the catalogue about a column fails.
    "be told apart without a catalogue query" in {
      exec("revoke select on pg_catalog.pg_attribute from public")
      val found = cases.map { case (label, query, _) => label -> answer(query, "reader") }
      found shouldBe cases.map { case (label, _, expected) => label -> expected }
    }
  }
}
