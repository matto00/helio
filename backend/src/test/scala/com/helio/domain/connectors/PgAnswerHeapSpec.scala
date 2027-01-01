package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import com.sun.management.ThreadMXBean
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.{BeforeAndAfterAll, Canceled, Outcome}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.management.ManagementFactory
import java.net.InetAddress
import java.sql.{Connection, ResultSet}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import javax.management.ObjectName
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

import PgWire._

/** HEL-2346: what driver 42.7.15 holds at the moments a read holds most, measured in about 1 MiB a case, against what the stream says is
 *  held. The fixed allowance for converting a number is left out of that figure and measured on its own.
 *
 *  A measurement, run on its own with `HELIO_PG_HELD_EVIDENCE=1` and canceled otherwise: its readings are of the whole heap, and it
 *  clears softly held objects by an allocation larger than the heap. */
class PgAnswerHeapSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val enabled = sys.env.get("HELIO_PG_HELD_EVIDENCE").contains("1")

  override def withFixture(test: NoArgTest): Outcome =
    if (enabled) super.withFixture(test) else Canceled("HELIO_PG_HELD_EVIDENCE is not set")

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val threads = ManagementFactory.getThreadMXBean.asInstanceOf[ThreadMXBean]

  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private var pg: EmbeddedPostgres = _

  override def beforeAll(): Unit = if (enabled) {
    pg =VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    val admin = pg.getPostgresDatabase.getConnection
    try {
      admin.createStatement().execute((1 to 40).map(i => s"CREATE TYPE mood_$i AS ENUM ('ok')").mkString("; "))
      ()
    } finally admin.close()
  }

  override def afterAll(): Unit = if (enabled) pg.close()

  /** One allocation larger than the heap: softly held objects are cleared before it fails, and nothing is kept. */
  private def clearSoft(): Unit =
    try { new Array[Byte](math.min(Runtime.getRuntime.maxMemory, Int.MaxValue - 16L).toInt).length; () }
    catch { case _: OutOfMemoryError => () }

  /** The bytes of all live objects, from the JVM's class histogram (which collects first). The heap's own filler objects are left out:
   *  they are the unused ends of regions, and they vary from one collection to the next. */
  private def used(): Long = {
    clearSoft()
    val table = ManagementFactory.getPlatformMBeanServer
      .invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
        Array[AnyRef](Array.empty[String]), Array(classOf[Array[String]].getName))
      .toString.split("\n").map(_.trim.split("\\s+"))
    val total  = table.collectFirst { case Array("Total", _, bytes) => bytes.toLong }.get
    val filler = table.collect { case columns if columns.length > 3 && columns(3).contains("Filler") => columns(2).toLong }.sum
    total - filler
  }

  private def within(name: String, measured: Long, counted: Long): Unit = {
    println(f"PG-HELD $name: held $measured%,d counted $counted%,d")
    info(f"$name: held $measured%,d, counted $counted%,d")
    measured should be <= counted
    ()
  }

  private def connect(port: Int, user: String, password: String): Connection = {
    val config = SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", port, "postgres", user, password, "SELECT 1"))
    SqlConnectorDriver.connect(config, resolveLocal, admitAll)
  }

  private def checked(conn: Connection): PgAnswerStream = SqlOpenConnection.sockets(conn).flatMap(_.checkedSocket).get.answers

  /** What the stream counts as held, without the allowance for converting a number. */
  private def counted(conn: Connection): Long = checked(conn).heldBytes - checked(conn).limits.numberBytes

  /** Runs `body` on a statement of a read with fetches of ten rows, charged to an account of a large pool. */
  private def statement[T](conn: Connection, query: String)(body: (() => ResultSet) => T): T = {
    val hold    = new RowsHold(new WeightedReadPool(256L * 1024 * 1024), ClaimBudget.perClaim(1.second))
    val account = Await.result(hold.claimAndOpen(32L * 1024 * 1024), 5.seconds).get
    conn.setAutoCommit(false)
    try PgAnswerStatement.around(conn, account, SqlReadCaps.default) {
      val prepared = conn.prepareStatement(query)
      prepared.setFetchSize(10)
      try body(() => prepared.executeQuery())
      finally prepared.close()
    } finally {
      account.settle()
      hold.close()
    }
  }

  private def price(bytes: Long, ascii: Boolean): Long = {
    val (string, passing) = PgAnswerHeld.asText(bytes, ascii)
    string + passing
  }

  // Cells over the mark: one ASCII throughout, and one with a single other character.
  Seq(("ASCII", "x" * 1500000, true), ("one wide character", "x" * 1499996 + "中", false)).foreach { case (kind, value, ascii) =>
    s"A cell of 1.5 MB of $kind text" should {
      "be turned into text within its price" in {
        val answer = PgScriptedAnswer(rowDescription(column("v")), concat(row(text(value)), command("SELECT 1")))
        val server = new PgScriptedServer(PgScript(answer))
        try {
          val conn = connect(server.port, "someuser", "somepassword")
          try statement(conn, "SELECT v FROM t") { run =>
            val rs = run()
            rs.next() shouldBe true
            val length = value.getBytes("UTF-8").length
            val before = used()
            val start  = threads.getCurrentThreadAllocatedBytes
            var string = rs.getString(1)
            val made   = threads.getCurrentThreadAllocatedBytes - start
            within(s"large $kind cell, allocated to turn it into text", made, price(length, ascii) + 200)
            within(s"large $kind cell, its string held", used() - before, PgAnswerHeld.asText(length, ascii)._1 + 20000)
            string.length shouldBe value.length
            string = null
          }
          finally conn.close()
        } finally server.close()
      }
    }
  }

  private val Text = Seq("ASCII" -> "x" * 100000, "one wide character" -> ("中" + "x" * 99997))

  Text.foreach { case (kind, value) =>
    s"A batch of ten cells of $kind text" should {

      "be covered while the next batch arrives, and while its largest row is turned into text" in {
        val rows    = concat(Array.fill(10)(row(text(value))): _*)
        val arrived = new CountDownLatch(1)
        val release = new CountDownLatch(1)
        val paused  = msg('s', Array.emptyByteArray)
        val answer  = PgScriptedAnswer(rowDescription(column("v")), concat(rows, paused), later = Some(rows))
        // The second batch's rows are sent, and the message that ends them only after the measurement: both batches are held.
        val script = PgScript(answer, afterLater = () => {
          arrived.countDown()
          release.await(60, TimeUnit.SECONDS)
          paused
        })
        val server = new PgScriptedServer(script)
        try {
          val conn = connect(server.port, "someuser", "somepassword")
          try {
            val before = used()
            statement(conn, "SELECT v FROM t") { run =>
              val rs = run()
              within(s"$kind, first batch", used() - before, counted(conn))
              val reading = Future { (1 to 11).foreach(_ => rs.next()) }
              arrived.await(60, TimeUnit.SECONDS) shouldBe true
              Thread.sleep(500) // the rows are sent; the driver may still be taking them off the socket
              within(s"$kind, second batch arriving", used() - before, counted(conn))
              release.countDown()
              Await.result(reading, 30.seconds)
              val allocatedBefore = threads.getCurrentThreadAllocatedBytes
              val converted       = rs.getString(1)
              val allocated       = threads.getCurrentThreadAllocatedBytes - allocatedBefore
              within(s"$kind, its largest row as text", used() - before, counted(conn))
              // The formula counts the characters' bytes; the strings' own headers, well under 200 bytes a cell, are beside it.
              val length = value.getBytes("UTF-8").length
              within(s"$kind, everything allocated to turn one row into text", allocated, price(length, ascii = false) + 200)
              converted.length shouldBe value.length
            }
          } finally conn.close()
        } finally {
          release.countDown()
          server.close()
        }
      }
    }
  }

  "A type lookup during a batch" should {
    "be covered" in {
      val conn = connect(pg.getPort, "postgres", "postgres")
      try {
        val before = used()
        statement(conn, "SELECT repeat('x', 100000), 'ok'::mood_1 FROM generate_series(1, 30)") { run =>
          val rs = run()
          rs.next() shouldBe true
          rs.getMetaData.getColumnType(2)
          within("a lookup during a batch", used() - before, counted(conn))
        }
      } finally conn.close()
    }
  }

  "What type lookups leave with a connection" should {
    "be covered by what the connection is counted to keep" in {
      val conn = connect(pg.getPort, "postgres", "postgres")
      try {
        def lookup(i: Int): Unit = statement(conn, s"SELECT 'ok'::mood_$i") { run =>
          val rs = run()
          rs.next()
          rs.getMetaData.getColumnType(1)
          rs.close()
        }
        lookup(1)
        conn.rollback()
        val before = used()
        (2 to 40).foreach(lookup)
        conn.rollback()
        within("39 type lookups", used() - before, checked(conn).lastingBytes)
      } finally conn.close()
    }
  }

  "The read buffer after a large message" should {
    "be covered by what the connection is counted to keep" in {
      val large  = setting("application_name", "n" * 200000)
      val script = PgScript(PgScriptedAnswer(rowDescription(column("v")), concat(row(text("a")), command("SELECT 1"))), atEnd = large)
      val server = new PgScriptedServer(script)
      try {
        val conn = connect(server.port, "someuser", "somepassword")
        try {
          val before = used()
          conn.setAutoCommit(false)
          conn.createStatement().executeQuery("SELECT v FROM t").close()
          conn.rollback()
          within("the buffer and a setting of 200,000 characters", used() - before, checked(conn).lastingBytes)
        } finally conn.close()
      } finally server.close()
    }
  }

  "Converting a number cell" should {
    "allocate no more than the allowance" in {
      val conn = connect(pg.getPort, "postgres", "postgres")
      try statement(conn, "SELECT (repeat('9', 131000) || '.' || repeat('1', 16000))::numeric, 9223372036854775807::int8") { run =>
        val rs = run()
        rs.next() shouldBe true
        def allocated(body: => Any): Long = {
          val start = threads.getCurrentThreadAllocatedBytes
          body
          threads.getCurrentThreadAllocatedBytes - start
        }
        within("the longest numeric cell as a double", allocated(rs.getDouble(1)), checked(conn).limits.numberBytes)
        within("a whole number cell", allocated(rs.getLong(2)), checked(conn).limits.numberBytes)
      } finally conn.close()
    }
  }
}
