package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, SqlTlsMode, UserId}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.SqlTestTls
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.postgresql.PGConnection
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.sql.{Connection, SQLException}
import java.time.Instant
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

import PgWire._

/** HEL-2346: reads of a PostgreSQL source against a small rows pool, with every figure of production divided by 32: a 1 MiB reserve and
 *  fetch limit, a 6 MiB budget, an 11 MiB pool. */
class PgAnswerRoomSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val KiB    = 1024L
  private val MiB    = 1024L * KiB
  private val caps   = SqlReadCaps.default.copy(fetchRows = 10, fetchBufferBytes = MiB, budgetBytes = 6 * MiB)
  private val PoolOf = 11 * MiB

  private var pg: EmbeddedPostgres = _

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    val admin = pg.getPostgresDatabase.getConnection
    try {
      val statement = admin.createStatement()
      statement.execute((1 to 40).map(i => s"CREATE TYPE mood_$i AS ENUM ('ok', 'fine')").mkString("; "))
      ()
    } finally admin.close()
  }

  override def afterAll(): Unit = pg.close()

  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private def config(query: String) =
    SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", pg.getPort, "postgres", "postgres", "postgres", query))
  private def source(query: String) =
    SqlSource(DataSourceId("s-pg-room"), "orders", UserId("u-pg-room"), Instant.now(), Instant.now(), config(query))
  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  /** `rows` rows of one text cell of `length` characters. */
  private def texts(rows: Int, length: Long) = s"select repeat('x', $length) as t from generate_series(1, $rows)"

  private def unit(pool: WeightedReadPool) = new RowsHold(pool, ClaimBudget.perClaim(200.millis))

  private def open(query: String, limits: SqlReadCaps = caps): Connection =
    SqlConnectorDriver.connect(config(query), resolveLocal, admitAll, caps = limits)

  private def read(query: String, pool: WeightedReadPool, limits: SqlReadCaps = caps): Either[String, Int] = {
    val hold = unit(pool)
    try await(SqlConnectorDriver.execute(config(query), 100, resolveLocal, admitAll, limits, hold)).map(_.size)
    finally hold.close()
  }

  /** Returns once the server is running the fetch of `query` that sleeps. */
  private def awaitRunning(query: String): Unit = {
    val admin = pg.getPostgresDatabase.getConnection
    try {
      val statement = admin.prepareStatement("SELECT count(*) FROM pg_stat_activity WHERE wait_event = 'PgSleep' AND query = ?")
      statement.setString(1, query)
      def sleeping = {
        val rs = statement.executeQuery()
        rs.next()
        rs.getInt(1) > 0
      }
      val giveUp = System.nanoTime() + 10.seconds.toNanos
      while (!sleeping && System.nanoTime() < giveUp) Thread.sleep(10)
    } finally admin.close()
  }

  "With nothing else running" should {
    val cell = MiB - 100

    "give the budget message, not the busy one, for a result over the read's budget" in {
      val pool = new WeightedReadPool(PoolOf)
      read(texts(3, cell), pool, caps.copy(fetchRows = 1)) shouldBe Left(SourceReadLimits.sqlBudgetMessage(6 * MiB))
      pool.inUse shouldBe 0L
    }

    "read a result just within it, also one very large cell" in {
      val pool = new WeightedReadPool(PoolOf)
      read(texts(2, cell), pool, caps.copy(fetchRows = 1)) shouldBe Right(2)
      read(texts(1, cell), pool) shouldBe Right(1)
      pool.inUse shouldBe 0L
    }
  }

  "A read for which the pool has no room" should {

    /** Two batches of 900 KiB are held at once, which is above the 1 MiB reserve. */
    val large = texts(30, 90 * KiB)

    "answer busy, close its connection and leave nothing charged" in {
      val pool   = new WeightedReadPool(2 * MiB)
      val made   = ArrayBuffer.empty[Connection]
      val hold   = unit(pool)
      val filler = unit(pool)
      await(filler.claim(512 * KiB)) shouldBe true
      val registry = new SqlPoolRegistry(opener = (c, r, b) => {
        val conn = SqlConnectorDriver.connect(c, r, b, caps = caps)
        made.synchronized(made += conn)
        conn
      })
      val done = await(SqlConnectorDriver.executePooled(source(large), 30, resolveLocal, admitAll, registry, caps, hold))
      done shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      made.head.isClosed shouldBe true
      hold.close()
      pool.inUse shouldBe 512 * KiB
      filler.close()
    }

    "answer busy for what the driver holds alone, when the kept rows would fit" in {
      // One cell of 900,000 characters: about 2 MiB kept as a row, about 5.5 MiB while the driver holds it and turns it into text. Of
      // the pool's 11 MiB, 4 are left: the reserve and the kept row fit, what the driver holds beyond the reserve does not.
      val pool   = new WeightedReadPool(PoolOf)
      val filler = unit(pool)
      await(filler.claim(7 * MiB)) shouldBe true
      val hold = unit(pool)
      val wide = "select repeat('x', 900000) || chr(20013) as t"
      await(SqlConnectorDriver.execute(config(wide), 1, resolveLocal, admitAll, caps, hold)) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      hold.close()
      pool.inUse shouldBe 7 * MiB
      filler.close()
    }

    "answer busy before any connection when the reserve itself cannot be held" in {
      val pool  = new WeightedReadPool(2 * MiB)
      val group = new RowsHold(pool, ClaimBudget.perClaim(200.millis), group = true)
      await(group.claim(2 * MiB)) shouldBe true
      val sibling = await(group.claimAndOpen(2 * MiB)).get
      sibling.charge(3 * MiB / 2) shouldBe true
      sibling.settle()
      var resolved = 0
      val resolve  = (h: String) => { resolved += 1; resolveLocal(h) }
      await(SqlConnectorDriver.execute(config(large), 30, resolve, admitAll, caps, group)) shouldBe Left(SourceReadLimits.SourceRowsBusyMessage)
      resolved shouldBe 0
      group.close()
      pool.inUse shouldBe 0L
    }
  }

  "The account of a statement" should {

    /** Runs `body` on a statement charged to a new account of the reserve's size; nothing may stay beside the kept rows when it ends. */
    def statement(query: String)(body: (Connection, RowsAccount) => Unit): Unit = {
      val pool    = new WeightedReadPool(PoolOf)
      val hold    = unit(pool)
      val account = await(hold.claimAndOpen(MiB)).get
      val conn    = open(query)
      try {
        SqlReadOnlyTxn.begin(conn, "postgresql")
        body(conn, account)
        account.heldBeside shouldBe 0L
        account.settle()
        hold.close()
        pool.inUse shouldBe 0L
      } finally conn.close()
    }

    def readAll(conn: Connection, query: String, account: RowsAccount, limits: SqlReadCaps = caps): Try[Int] =
      Try(PgAnswerStatement.around(conn, account, limits)(SqlRowReader.read(conn, config(query), 100, limits, account)).size)

    val two = texts(20, 90 * KiB)

    "be detached after a read that succeeds" in statement(two) { (conn, account) =>
      readAll(conn, two, account, caps.copy(budgetBytes = 20 * MiB)) shouldBe Success(20)
      account.charged should be > 3 * MiB // the kept rows
    }

    "be detached after a read that fails" in {
      val failing = "select repeat('x', 92160) || case when g = 15 then (1 / 0)::text else '' end from generate_series(1, 20) g"
      statement(failing) { (conn, account) =>
        readAll(conn, failing, account).isFailure shouldBe true
        ()
      }
    }

    "be detached after a cancel" in {
      val slow = "select repeat('x', 92160) || case when g = 15 then pg_sleep(20)::text else '' end from generate_series(1, 20) g"
      statement(slow) { (conn, account) =>
        var held = 0L
        val failure = intercept[SQLException] {
          PgAnswerStatement.around(conn, account, caps) {
            val statement = conn.createStatement()
            statement.setFetchSize(10)
            val rs = statement.executeQuery(slow)
            held = account.heldBeside
            // Through the connection: a statement's own cancel does nothing while a later batch is fetched.
            val cancel = Future { awaitRunning(slow); conn.unwrap(classOf[PGConnection]).cancelQuery() }
            try while (rs.next()) ()
            finally Await.result(cancel, 15.seconds)
          }
        }
        held should be > 0L
        failure.getSQLState shouldBe "57014"
      }
    }

    "be detached after the read's deadline" in {
      val slow = "select repeat('x', 92160) || case when g = 15 then pg_sleep(20)::text else '' end from generate_series(1, 20) g"
      statement(slow) { (conn, account) =>
        readAll(conn, slow, account, caps.copy(deadline = 1.second)).failed.get shouldBe a[SqlReadDeadlineException]
        ()
      }
    }
  }

  "Several large reads at once" should {
    "stay inside a small pool: one more than it has room for is refused, and reads again when one has ended" in {
      val query = texts(30, 90 * KiB)
      // Reads up to its second batch, calling `arrived` while it holds it. `grew` is told what the unit holds each time it borrows.
      def secondBatch(pool: WeightedReadPool, arrived: () => Unit, grew: Long => Unit = _ => ()): Unit = {
        val hold = new RowsHold(pool, ClaimBudget.perClaim(200.millis)) {
          override private[connectors] def borrow(bytes: Long): Option[Long] = {
            val got = super.borrow(bytes)
            grew(heldBytes)
            got
          }
        }
        val account = Await.result(hold.claimAndOpen(MiB), 5.seconds).get
        val conn    = open(query)
        try {
          conn.setAutoCommit(false)
          // The budget is set to the reserve, so that these small pools leave the row's text room to be counted.
          PgAnswerStatement.around(conn, account, caps.copy(budgetBytes = MiB)) {
            val statement = conn.createStatement()
            statement.setFetchSize(10)
            val rs = statement.executeQuery(query)
            account.charge(MiB) shouldBe true
            (1 to 11).foreach(_ => rs.next())
            arrived()
            statement.close()
          }
        } finally {
          account.settle()
          hold.close()
          conn.close()
        }
      }

      // What one read holds beyond its reserve: while it keeps its second batch, and at most on the way there.
      val probe  = new WeightedReadPool(PoolOf)
      var beyond = 0L
      var most   = 0L
      secondBatch(probe, () => beyond = probe.inUse - MiB, held => most = math.max(most, held - MiB))
      beyond should be > 64 * KiB
      most should be > 2 * beyond

      // Room for three reserves, one read keeping what it holds, and one more at its most: a third at its most does not fit.
      val pool    = new WeightedReadPool(3 * MiB + beyond + most + beyond / 2)
      val finish  = new CountDownLatch(1)
      val threads = Executors.newFixedThreadPool(2)
      try {
        val running = (1 to 2).map { _ =>
          val holding = new CountDownLatch(1)
          val read = threads.submit(new Runnable {
            def run(): Unit = secondBatch(pool, () => { holding.countDown(); finish.await(30, TimeUnit.SECONDS); () })
          })
          holding.await(30, TimeUnit.SECONDS) shouldBe true
          read
        }
        pool.inUse shouldBe 2 * MiB + 2 * beyond
        intercept[SqlRowsBusyException](secondBatch(pool, () => ()))
        pool.inUse shouldBe 2 * MiB + 2 * beyond
        finish.countDown()
        running.foreach(_.get(30, TimeUnit.SECONDS))
        secondBatch(pool, () => ())
        pool.inUse shouldBe 0L
      } finally {
        finish.countDown()
        threads.shutdown()
      }
    }
  }

  "A pooled connection" should {

    def pooled(query: String, registry: SqlPoolRegistry) =
      await(SqlConnectorDriver.executePooled(source(query), 5000, resolveLocal, admitAll, registry)).map(_.size)

    final class Recording(opener: (SqlSourceConfig, String => Try[Array[InetAddress]], (String, InetAddress) => Boolean) => Connection) {
      val made     = ArrayBuffer.empty[Connection]
      val registry = new SqlPoolRegistry(opener = (c, r, b) => { val conn = opener(c, r, b); made.synchronized(made += conn); conn })
    }

    def real = new Recording((c, r, b) => SqlConnectorDriver.connect(c, r, b))

    "be opened with the driver's statement cache off, so it keeps no description of earlier query texts" in {
      SqlConnectorDriver.connectionProperties(config("SELECT 1")).getProperty("preparedStatementCacheQueries") shouldBe "0"
    }

    "be kept over many query texts, with types the driver has to look up" in {
      val rec = real
      (1 to 40).foreach(i => pooled(s"select 'ok'::mood_$i as m, $i as n", rec.registry) shouldBe Right(1))
      rec.made.size shouldBe 1
      rec.made.head.isClosed shouldBe false
      val lasting = SqlOpenConnection.sockets(rec.made.head).flatMap(_.checkedSocket).get.answers.lastingBytes
      lasting should be < PgAnswerLimits.KeptBetweenBytes
      rec.made.head.close()
    }

    "be kept after a result of 1,664 columns" in {
      val rec     = real
      val columns = (1 to PgAnswerLimits.MaxColumns).map(i => s"true AS ${"c" * 55}_$i").mkString(", ")
      (1 to 3).foreach(_ => pooled(s"select $columns", rec.registry) shouldBe Right(1))
      rec.made.size shouldBe 1
      rec.made.head.close()
    }

    /** `count` settings of 40 KiB, each a new one. */
    def settings(count: Int) = concat((1 to count).map(i => setting(s"helio_$i", "s" * (40 * 1024))): _*)

    /** Two reads of a scripted server that says `login` and, with the answer to each closing rollback, `atEnd`; the connections made. */
    def twoReads(login: Array[Byte] = Array.emptyByteArray, atEnd: Array[Byte] = Array.emptyByteArray): Seq[Connection] = {
      val answer = PgScriptedAnswer(rowDescription(column("v")), concat(row(text("a")), command("SELECT 1")))
      val server = new PgScriptedServer(PgScript(answer, login = login, atEnd = atEnd))
      try {
        val rec = new Recording((c, r, b) => SqlConnectorDriver.connect(c, r, b))
        val src = SqlSource(DataSourceId("s-pg-kept"), "orders", UserId("u-pg-room"), Instant.now(), Instant.now(),
          SqlSourceConfig("postgresql", "localhost", server.port, "postgres", "someuser", "somepassword", "SELECT v FROM t",
            tlsMode = SqlTlsMode.Insecure))
        (1 to 2).foreach(_ => await(SqlConnectorDriver.executePooled(src, 10, resolveLocal, admitAll, rec.registry)).map(_.size) shouldBe Right(1))
        val closed = rec.made.toSeq
        rec.registry.discard(src.id, src.ownerId)
        closed
      } finally server.close()
    }

    "be kept when what it keeps is small" in {
      twoReads(atEnd = setting("application_name", "a")).size shouldBe 1
    }

    // Four settings of 40 KiB: within the settings limit, above what a connection may keep.
    "be closed, not refused, when it keeps more than its figure" in {
      val made = twoReads(login = settings(4))
      made.size shouldBe 2
      made.foreach(_.isClosed shouldBe true)
    }

    "be closed when the answers to its closing step take it above its figure" in {
      val made = twoReads(atEnd = settings(4))
      made.size shouldBe 2
      made.foreach(_.isClosed shouldBe true)
    }

    "be closed when an answer to its closing step is over the limits" in {
      // Eight are over the settings limit, so the closing step itself is refused. The read has its rows all the same.
      val made = twoReads(atEnd = settings(8))
      made.size shouldBe 2
      made.foreach(_.isClosed shouldBe true)
    }
  }
}
