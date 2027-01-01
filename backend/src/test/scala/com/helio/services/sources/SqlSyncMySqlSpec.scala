package com.helio.services.sources

import com.helio.domain.connectors.SqlSyncMessages
import com.helio.domain.model.SqlSourceConfig
import com.helio.testkit.{TempDirectorySupport, ThrowawayMySql}
import org.scalatest.Outcome
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, Types}
import java.util.TimeZone

/** HEL-2279 C1: the sync against a real MySQL or MariaDB server. Cancelled where the machine has no server program; CI must have one. */
class SqlSyncMySqlSpec extends AnyWordSpec with Matchers with SqlSyncServiceFixture with TempDirectorySupport {

  /** The server's own zone has a clock change, which `TIMESTAMP` values pass through in a session of that zone. */
  private val ServerZone = "Europe/Berlin"

  private var server: Option[ThrowawayMySql] = None

  override def beforeAll(): Unit = {
    super.beforeAll()
    server = ThrowawayMySql.serverProgram.map(_ => ThrowawayMySql.start(newTempDir("mysql-spec"), ServerZone))
    server.foreach(s => info(s"server: ${s.flavour}"))
  }

  override def afterAll(): Unit = {
    server.foreach(_.close())
    super.afterAll()
  }

  override def withFixture(test: NoArgTest): Outcome =
    if (server.isDefined) super.withFixture(test)
    else if (sys.env.get("CI").contains("true")) fail("no mysqld or mariadbd program on this CI machine")
    else cancel("no mysqld or mariadbd program on this machine")

  private def mysql: ThrowawayMySql = server.getOrElse(fail("no server"))

  override protected def sourceConnection(): Connection = mysql.connection()

  override protected def sourceConfig(query: String, column: String, rowCap: Option[Int]): SqlSourceConfig =
    super.sourceConfig(query, column, rowCap).copy(dialect = "mysql", port = mysql.port, database = mysql.database, user = mysql.user,
      password = mysql.password)

  /** Values written as UTC instants, whatever the server's zone is. */
  private def execUtc(statements: String*): Unit = exec(("SET time_zone = '+00:00'" +: statements): _*)

  private def syncsValues(kind: String, first: String, second: String, text: String): Unit =
    withClue(s"$kind: ") {
      val table = newTable(s"id int, at $kind NULL")
      execUtc(s"INSERT INTO $table VALUES (1, $first)")
      val source = newSource(s"SELECT * FROM $table", column = "at")
      sync(source)
      state(source).cursor.map(_.text) shouldBe Some(text)
      execUtc(s"INSERT INTO $table VALUES (2, $second)", s"INSERT INTO $table VALUES (3, $first)")
      sync(source)
      ids(source) shouldBe Vector(1, 2, 3)
      state(source).cursorRows shouldBe 1
    }

  private def withJvmZone(zone: String)(body: => Unit): Unit = {
    val before = TimeZone.getDefault
    TimeZone.setDefault(TimeZone.getTimeZone(zone))
    try body
    finally TimeZone.setDefault(before)
  }

  private def acrossTheRepeatedHour(): Unit = {
    val table = newTable("id int, at timestamp NULL")
    // 00:30 and 01:30 UTC are both 02:30 on the server's wall clock that night.
    execUtc(s"INSERT INTO $table VALUES (1, '2025-10-26 00:00:00'), (2, '2025-10-26 00:30:00')")
    val source = newSource(s"SELECT * FROM $table", column = "at")
    sync(source)
    execUtc(s"INSERT INTO $table VALUES (3, '2025-10-26 00:45:00'), (4, '2025-10-26 01:30:00')")
    sync(source)
    ids(source) shouldBe Vector(1, 2, 3, 4)
    column(source, "at").map(_.take(19)) shouldBe
      Vector("2025-10-26 00:00:00", "2025-10-26 00:30:00", "2025-10-26 00:45:00", "2025-10-26 01:30:00")
    sync(source)
    ids(source) shouldBe Vector(1, 2, 3, 4)
  }

  "a MySQL or MariaDB source" should {
    "read on from the exact value of each accepted type" in {
      syncsValues("datetime(6)", "'2026-01-01 10:00:00.123456'", "'2026-01-01 10:00:00.123457'", "2026-01-01T10:00:00.123456")
      syncsValues("timestamp(6)", "'2026-01-01 10:00:00.123456'", "'2026-01-01 10:00:00.123457'", "2026-01-01T10:00:00.123456Z")
      syncsValues("date", "'2026-01-01'", "'2026-01-02'", "2026-01-01")
      syncsValues("decimal(30,6)", "100000000000000000000.000001", "100000000000000000000.000002", "100000000000000000000.000001")
      syncsValues("bigint", "9223372036854775000", "9223372036854775001", "9223372036854775000")
      syncsValues("bigint unsigned", "18446744073709551000", "18446744073709551001", "18446744073709551000")
      syncsValues("int unsigned", "4294967000", "4294967001", "4294967000")
    }

    "do the same when the JVM's zone is not UTC" in withJvmZone("Pacific/Auckland") {
      syncsValues("datetime(6)", "'2026-01-01 10:00:00.123456'", "'2026-01-01 10:00:00.123457'", "2026-01-01T10:00:00.123456")
      syncsValues("timestamp(6)", "'2026-04-04 14:00:00.000001'", "'2026-04-04 14:00:00.000002'", "2026-04-04T14:00:00.000001Z")
    }

    "neither skip nor repeat a TIMESTAMP in the hour that a clock change repeats" in acrossTheRepeatedHour()

    "do so too when the JVM's own zone has that clock change" in withJvmZone("Europe/Berlin")(acrossTheRepeatedHour())

    "store every DECIMAL as the driver's own double, stored ones and computed ones" in {
      val table = newTable("id int, wide decimal(65,30), small decimal(20,5), padded decimal(12,4) zerofill, plain decimal(20,6) unsigned")
      val most  = "9" * 35 + "." + "9" * 30
      exec(s"INSERT INTO $table VALUES (1, $most, 0, 12.34, 12345678901234.000001)", s"INSERT INTO $table VALUES (2, -$most, -0.00001, 0, 0)")
      val query = s"SELECT t.*, t.wide / 3 AS divided, t.id / 7 AS ratio, (SELECT SUM(wide) FROM $table) AS total, " +
        s"(SELECT AVG(plain) FROM $table) AS mean FROM $table t"
      val names  = Vector("wide", "small", "padded", "plain", "divided", "ratio", "total", "mean")
      val source = newSource(query)
      sync(source)

      val connection = sourceConnection()
      try {
        val rs = connection.createStatement().executeQuery(query + " ORDER BY id")
        val driver = Iterator.continually(rs).takeWhile(_.next()).map { row =>
          names.map { name =>
            row.getMetaData.getColumnType(row.findColumn(name)) shouldBe Types.DECIMAL
            BigDecimal(row.getDouble(name))
          }
        }.toVector
        names.map(name => column(source, name).map(BigDecimal(_))) shouldBe driver.transpose
      } finally connection.close()
    }

    "go on when a decimal cursor column became a whole-number one" in {
      val table = newTable("id decimal(10,0)")
      exec(s"INSERT INTO $table VALUES (1), (2)")
      val source = newSource(s"SELECT * FROM $table")
      sync(source)
      exec(s"ALTER TABLE $table MODIFY id bigint", s"INSERT INTO $table VALUES (3)")
      sync(source)
      // A decimal column's values are stored as doubles, as a `replace` read gives them.
      column(source, "id").map(BigDecimal(_)).sorted shouldBe Vector(BigDecimal(1), BigDecimal(2), BigDecimal(3))
    }

    "refuse a column that changed from DATETIME to TIMESTAMP" in {
      val table = newTable("at datetime(6)")
      exec(s"INSERT INTO $table VALUES ('2026-01-01 10:00:00')")
      val source = newSource(s"SELECT * FROM $table", column = "at")
      sync(source)
      exec(s"ALTER TABLE $table MODIFY at timestamp(6) NULL")
      refusal(source) shouldBe named(SqlSyncMessages.typeChanged("at"))
    }

    "refuse a boolean, a year or a text column, a null value and two columns of one name" in {
      def onTable(columns: String, row: String, query: String = "SELECT * FROM %s"): String = {
        val table = newTable(columns)
        exec(s"INSERT INTO $table VALUES ($row)")
        val source = newSource(query.format(table))
        val text   = refusal(source)
        stored(source) shouldBe empty
        text
      }
      onTable("id tinyint(1)", "1") shouldBe named(SqlSyncMessages.typeNotAllowed("id"))
      onTable("id year", "2026") shouldBe named(SqlSyncMessages.typeNotAllowed("id"))
      onTable("id varchar(10)", "'a'") shouldBe named(SqlSyncMessages.typeNotAllowed("id"))
      onTable("id int", "NULL") shouldBe named(SqlSyncMessages.nullValues("id"))
      onTable("id int", "1", "SELECT id, id FROM %s") shouldBe named(SqlSyncMessages.DuplicateName)
      onTable("id int", "1", "SELECT a.id, b.id FROM %1$s a JOIN %1$s b ON a.id = b.id") shouldBe named(SqlSyncMessages.DuplicateName)
    }

    "read a query with a limit inside it, and take a small whole number as a cursor" in {
      val table = newTable("id tinyint")
      exec(s"INSERT INTO $table VALUES (1), (2), (3)")
      val source = newSource(s"SELECT * FROM (SELECT * FROM $table ORDER BY id LIMIT 2) s")
      sync(source)
      ids(source) shouldBe Vector(1, 2)
    }
  }
}
