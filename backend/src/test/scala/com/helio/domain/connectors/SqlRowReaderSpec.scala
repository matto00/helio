package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig
import com.mysql.cj.exceptions.CJPacketTooBigException
import com.mysql.cj.jdbc.exceptions.PacketTooBigException
import org.scalatest.matchers.should.Matchers
import spray.json.{JsNumber, JsValue}
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{SQLException, Types}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.duration._
import scala.util.Try

/** HEL-1963 design D2a, D3, D4, D5 against a fake streaming connection, which is what lets a spec assert call ORDER (abort before close),
 *  the rows pulled after a refusal, the fetch sizes set and the timing of a stalled fetch, none of which a real server shows. */
class SqlRowReaderSpec extends AnyWordSpec with Matchers {

  private def cfg(dialect: String = "postgresql") = SqlSourceConfig(dialect, "localhost", 5432, "db", "u", "p", "select 1")
  private val perRow1000 = SourceReadLimits.sqlRowBytes(SourceReadLimits.sqlStringBytes(1000))

  private def read(fake: FakeStreamingJdbc, caps: SqlReadCaps, dialect: String = "postgresql", maxRows: Int = 1000000): Try[Seq[Map[String, JsValue]]] =
    Try(SqlRowReader.read(fake.conn, cfg(dialect), maxRows, caps))

  private def indexOf(fake: FakeStreamingJdbc, event: String): Int = fake.events.indexOf(event)

  "SqlRowReader budget (D4)" should {
    "stop at the first row whose estimate passes the budget, pull no further row, and abort before it closes the result" in {
      val caps    = SqlReadCaps.default.copy(fetchBufferBytes = 100 * 1024, budgetBytes = 1024 * 1024)
      val allowed = ((caps.budgetBytes - caps.fetchBufferBytes) / perRow1000).toInt
      val fake    = new FakeStreamingJdbc(rows = 100000, valueLength = 1000)
      val result  = read(fake, caps)
      result.failed.get shouldBe SqlReadLimitException(SourceReadLimits.sqlBudgetMessage(caps.budgetBytes))
      fake.rowsPulled shouldBe allowed + 1
      indexOf(fake, "abort") should (be >= 0 and be < indexOf(fake, "rs.close"))
    }

    "admit a read whose estimate plus reserve equals the budget exactly and refuse one row more" in {
      val rows = 50
      val caps = SqlReadCaps.default.copy(fetchBufferBytes = 4096, budgetBytes = 4096 + rows * perRow1000)
      read(new FakeStreamingJdbc(rows, 1000), caps).get should have size rows
      read(new FakeStreamingJdbc(rows + 1, 1000), caps).failed.get shouldBe a[SqlReadLimitException]
    }

    "charge the reserve of the dialect: the mysql reserve is one row, not a fetch batch" in {
      val caps = SqlReadCaps.default.copy(fetchBufferBytes = 1024 * 1024, maxRowBytes = 4096, budgetBytes = 4096 + 10 * perRow1000)
      read(new FakeStreamingJdbc(10, 1000), caps, dialect = "mysql").get should have size 10
      read(new FakeStreamingJdbc(10, 1000), caps, dialect = "postgresql").failed.get shouldBe a[SqlReadLimitException]
    }
  }

  "SqlRowReader and what a caller keeps of a row (HEL-2279)" should {
    val price = 1000L
    val kept  = 500L
    val each  = SourceReadLimits.sqlRowBytes(SourceReadLimits.sqlStringBytes(10)) + price + kept

    def hooked(rows: Int, budget: Long, seen: => Unit, account: RowsAccount = null) = {
      val caps  = SqlReadCaps.default.copy(fetchBufferBytes = 4096, budgetBytes = 4096 + budget)
      val hooks = SqlRowReader.Hooks(row = _ => seen, price = _ => price, kept = _ => kept)
      Try(SqlRowReader.read(new FakeStreamingJdbc(rows).conn, cfg(), 100, caps, account, hooks))
    }

    "charge it to the budget and the pool with the row, and look at only the rows it admitted" in {
      var seen = 0
      val pool = new WeightedReadPool(1024 * 1024)
      val hold = new RowsHold(pool, ClaimBudget.request())
      val acct = hold.open(0L)
      hooked(3, 3 * each, seen += 1, acct).get should have size 3
      seen shouldBe 3
      acct.charged shouldBe 3 * each
      hold.close()

      seen = 0
      hooked(3, 3 * each - 1, seen += 1).failed.get shouldBe a[SqlReadLimitException]
      seen shouldBe 2
    }
  }

  "SqlRowReader and a mysql BIGINT UNSIGNED" should {
    def unsigned(text: String) =
      new FakeStreamingJdbc(1, number = Some(FakeNumberCell(Types.BIGINT, "BIGINT UNSIGNED", text, text)))

    "read the largest value, and one padded to the widest ZEROFILL" in {
      Vector("18446744073709551615", "0" * 235 + "18446744073709551615").foreach { text =>
        read(unsigned(text), SqlReadCaps.default, dialect = "mysql").get.head("t") shouldBe JsNumber(BigDecimal("18446744073709551615"))
      }
    }

    "fail the read on more than 20 digits, and judge the text's size before the row is looked at" in {
      read(unsigned("1" * 21), SqlReadCaps.default, dialect = "mysql").failed.toOption.map(_.getClass) shouldBe Some(classOf[SQLException])

      var looked = 0
      val long   = Try(SqlRowReader.read(unsigned("1" * 1000).conn, cfg("mysql"), 10, SqlReadCaps.default,
        hooks = SqlRowReader.Hooks(row = _ => looked += 1)))
      long.failed.toOption.map(_.getClass) shouldBe Some(classOf[SQLException])
      looked shouldBe 0
    }
  }

  "SqlRowReader and the size of a number" should {
    def number(sqlType: Int, cell: String, text: String) =
      new FakeStreamingJdbc(1, number = Some(FakeNumberCell(sqlType, "t", cell, text)))

    "check a PostgreSQL whole-number cell before it is converted" in {
      Vector("1.5", "1" * 21, "x", "-", "").foreach { text =>
        val fake = number(Types.BIGINT, text, text)
        withClue(s"'$text': ")(read(fake, SqlReadCaps.default).failed.toOption.map(_.getClass) shouldBe Some(classOf[SQLException]))
        fake.events should not contain "getLong"
      }
    }

    "not refuse a cell for its bytes alone, when the driver reads a plain number from it" in {
      // A binary cell whose bytes look like something else.
      val fake = number(Types.INTEGER, "abcd", "1633837924")
      read(fake, SqlReadCaps.default).isSuccess shouldBe true
      fake.events should contain("getLong")
    }

    "ask for no column type name on PostgreSQL" in {
      val fake = number(Types.BIGINT, "7", "7")
      read(fake, SqlReadCaps.default).isSuccess shouldBe true
      fake.events should not contain "getColumnTypeName"
    }

    "take only digits, a sign and a point in a mysql DECIMAL cell" in {
      Vector("1x5", "1 5", "1.2.3", "--1", "1-", ".", "-", "").foreach { text =>
        val fake = number(Types.DECIMAL, text, text)
        withClue(s"'$text': ") {
          read(fake, SqlReadCaps.default, dialect = "mysql").failed.toOption.map(_.getClass) shouldBe Some(classOf[SQLException])
          fake.events should not contain "getDouble"
        }
      }
      Vector("0", "-1.50", "+2", "000012.3400", "0.000000000000000000000000000000").foreach { text =>
        withClue(s"'$text': ")(read(number(Types.DECIMAL, text, text), SqlReadCaps.default, dialect = "mysql").isSuccess shouldBe true)
      }
    }

    "check the text of a mysql DECIMAL cell before it is converted" in {
      val widest = "-" + "0" * 188 + "9" * 35 + "." + "9" * 30
      read(number(Types.DECIMAL, widest, widest), SqlReadCaps.default, dialect = "mysql").isSuccess shouldBe true
      val over = number(Types.DECIMAL, "7" * 256, "7" * 256)
      read(over, SqlReadCaps.default, dialect = "mysql").failed.toOption.map(_.getClass) shouldBe Some(classOf[SQLException])
      over.events should not contain "getDouble"
    }
  }

  "SqlRowReader fetch settings (D2, D3)" should {
    "set the fixed PostgreSQL fetch size and the whole-read query timeout" in {
      val fake = new FakeStreamingJdbc(3)
      read(fake, SqlReadCaps.default).get should have size 3
      fake.events should contain("setFetchSize:500")
      fake.events should contain("setQueryTimeout:30")
      read(new FakeStreamingJdbc(1), SqlReadCaps.default.copy(fetchRows = 7)).isSuccess shouldBe true
    }

    "stream mysql row by row with Integer.MIN_VALUE" in {
      val fake = new FakeStreamingJdbc(3)
      read(fake, SqlReadCaps.default, dialect = "mysql").get should have size 3
      fake.events should contain(s"setFetchSize:${Integer.MIN_VALUE}")
      fake.events should not contain "setFetchSize:500"
    }

    "carry maxResultBuffer on PostgreSQL and a maxAllowedPacket below 16 MiB - 1 on mysql" in {
      SqlConnectorDriver.connectionProperties(cfg("postgresql")).getProperty("maxResultBuffer") shouldBe (32L * 1024 * 1024).toString
      val packet = SqlConnectorDriver.connectionProperties(cfg("mysql")).getProperty("maxAllowedPacket").toLong
      packet shouldBe 8L * 1024 * 1024
      packet should be < (16L * 1024 * 1024 - 1)
      SourceReadLimits.SqlMysqlStreamingFetchSize shouldBe Integer.MIN_VALUE
    }
  }

  "SqlRowReader refusal mapping (D5)" should {
    def failing(thrown: => Throwable, rowsBefore: Int = 2) = new FakeStreamingJdbc(10, onNext = n => if (n == rowsBefore + 1) throw thrown)

    "map the pgjdbc maxResultBuffer refusal (08S01 naming maxResultBuffer) to the PostgreSQL fetch message and abort first" in {
      val fake = failing(new SQLException("Result set exceeded maxResultBuffer limit. Received:  33619219; Current limit: 33554432", "08S01"))
      read(fake, SqlReadCaps.default).failed.get shouldBe SqlReadLimitException(SourceReadLimits.sqlPostgresFetchMessage(32L * 1024 * 1024))
      indexOf(fake, "abort") should (be >= 0 and be < indexOf(fake, "rs.close"))
    }

    "NOT map a plain 08S01 communication failure to a limit message" in {
      val fake = failing(new SQLException("An I/O error occurred while sending to the backend.", "08S01"))
      val e    = read(fake, SqlReadCaps.default).failed.get
      e should not be a[SqlReadLimitException]
      e shouldBe a[SQLException]
    }

    "map the real Connector/J packet-too-big exceptions to the mysql fetch message, abort first, and never drain" in {
      Seq[Throwable](new PacketTooBigException(16777215L, 8388608L),
        new SQLException("wrapped", "S1000", new CJPacketTooBigException(16777215L, 8388608L))).foreach { thrown =>
        val fake = failing(thrown)
        read(fake, SqlReadCaps.default, dialect = "mysql").failed.get shouldBe SqlReadLimitException(SourceReadLimits.sqlMysqlFetchMessage(8L * 1024 * 1024))
        indexOf(fake, "abort") should (be >= 0 and be < indexOf(fake, "rs.close"))
      }
    }
  }

  "SqlRowReader whole-read deadline (D2a)" should {
    val short = SqlReadCaps.default.copy(deadline = 1.second)

    "stop a steady slow stream promptly through the per-row check even when the driver keeps handing over buffered rows" in {
      // 600 rows x 20 ms = 12 s if nothing stops it; an aborted connection still returns the rows the driver already buffered.
      val fake  = new FakeStreamingJdbc(600, onNext = _ => Thread.sleep(20), failOnClosed = false)
      val start = System.nanoTime()
      val e     = read(fake, short).failed.get
      val took  = (System.nanoTime() - start) / 1e9
      e shouldBe a[SqlReadDeadlineException]
      took should be < 3.0
      indexOf(fake, "abort") should (be >= 0 and be < indexOf(fake, "rs.close"))
    }

    "end a later fetch that stalls past the deadline through the scheduled abort alone" in {
      // row 3 blocks like a socket read until the connection is aborted; the per-row check is never reached while it blocks.
      lazy val fake: FakeStreamingJdbc = new FakeStreamingJdbc(10, onNext = n => if (n == 3) fake.abortLatch.await(15, TimeUnit.SECONDS) )
      val start = System.nanoTime()
      val e     = read(fake, short).failed.get
      val took  = (System.nanoTime() - start) / 1e9
      e shouldBe a[SqlReadDeadlineException]
      took should (be >= 0.9 and be < 5.0)
      fake.events.count(_ == "abort") shouldBe 1
    }

    "report a deadline as SqlReadDeadlineException, never SqlReadLimitException, whatever the aborted driver throws" in {
      lazy val fake: FakeStreamingJdbc = new FakeStreamingJdbc(10, onNext = n => if (n == 3) { fake.abortLatch.await(15, TimeUnit.SECONDS); throw new SQLException("Socket closed", "08006") })
      val e = read(fake, short).failed.get
      e shouldBe SqlReadDeadlineException(1)
      e should not be a[SqlReadLimitException]
    }

    "report a deadline, not a success, when the timer fires during the call that ends the result (the finish loses the compare-and-set)" in {
      // Deterministic: the final next() (row 4, end of result) outlasts the deadline, the timer aborts, and the reader must not then claim FINISHED.
      val fake = new FakeStreamingJdbc(3, onNext = n => if (n == 4) Thread.sleep(1500), failOnClosed = false)
      val r    = read(fake, short)
      r.failed.get shouldBe SqlReadDeadlineException(1)
      fake.events.count(_ == "abort") shouldBe 1
    }

    "abort from the reader thread, before the result is closed, when only the per-row check can reach the deadline" in {
      // Read 1 stalls until its timer aborts; that abort then blocks, which keeps the one shared deadline thread busy. Read 2's own timer is
      // queued behind it and cannot fire, so the per-row check is the only path that can abort read 2.
      val release = new CountDownLatch(1)
      lazy val busy: FakeStreamingJdbc = new FakeStreamingJdbc(10,
        onNext = n => if (n == 3) busy.abortLatch.await(15, TimeUnit.SECONDS), onAbort = () => release.await(30, TimeUnit.SECONDS))
      try {
        read(busy, SqlReadCaps.default.copy(deadline = 300.millis)).failed.get shouldBe a[SqlReadDeadlineException]
        val fake = new FakeStreamingJdbc(1000, onNext = _ => Thread.sleep(5), failOnClosed = false)
        read(fake, SqlReadCaps.default.copy(deadline = 300.millis)).failed.get shouldBe a[SqlReadDeadlineException]
        fake.abortThreads.size shouldBe 1
        fake.abortThreads.get(0) should not be "sql-read-deadline"
        indexOf(fake, "abort") should (be >= 0 and be < indexOf(fake, "rs.close"))
      } finally release.countDown()
    }

    "fire a second read's deadline on time while a first read's abort blocks (HEL-1987 D10: the timer thread never runs an abort)" in {
      // Read 1 stalls until its timer aborts; its abort then blocks. Read 2 stalls in a fetch the same way, so only ITS scheduled abort can end it:
      // red while the abort runs on the one shared timer thread (read 2's task queues behind the blocked abort), green once it is handed off.
      val release = new CountDownLatch(1)
      lazy val busy: FakeStreamingJdbc = new FakeStreamingJdbc(10,
        onNext = n => if (n == 3) busy.abortLatch.await(15, TimeUnit.SECONDS), onAbort = () => release.await(30, TimeUnit.SECONDS))
      try {
        read(busy, SqlReadCaps.default.copy(deadline = 300.millis)).failed.get shouldBe a[SqlReadDeadlineException]
        lazy val second: FakeStreamingJdbc = new FakeStreamingJdbc(10, onNext = n => if (n == 3) second.abortLatch.await(15, TimeUnit.SECONDS))
        val start = System.nanoTime()
        read(second, SqlReadCaps.default.copy(deadline = 300.millis)).failed.get shouldBe a[SqlReadDeadlineException]
        ((System.nanoTime() - start) / 1e9) should be < 3.0
      } finally release.countDown()
    }

    "keep the deadline armed while an ordinary failure's cleanup drains the result, so a drain cannot outlast the deadline" in {
      // Connector/J's streaming close() reads the rest of the result off the socket; model it with a close that blocks until the abort.
      val fake  = new FakeStreamingJdbc(10, onNext = n => if (n == 3) throw new SQLException("Value out of range", "22003"), closeBlocksUntilAbort = true)
      val start = System.nanoTime()
      val e     = read(fake, short).failed.get
      val took  = (System.nanoTime() - start) / 1e9
      e shouldBe a[SQLException]
      e.asInstanceOf[SQLException].getSQLState shouldBe "22003"
      took should be < 5.0
      fake.events.count(_ == "abort") shouldBe 1
    }

    "never both succeed and abort when the read finishes right at the deadline" in {
      (1 to 40).foreach { i =>
        val fake = new FakeStreamingJdbc(10, onNext = _ => Thread.sleep(5))
        val r    = read(fake, SqlReadCaps.default.copy(deadline = (20 + i).millis))
        if (r.isSuccess) { fake.events.count(_ == "abort") shouldBe 0; fake.events should not contain "conn.close" }
        else {
          r.failed.get shouldBe a[SqlReadDeadlineException]
          // The timer hands the abort to a kill thread, and the read can return before that thread has made it.
          fake.abortLatch.await(15, TimeUnit.SECONDS) shouldBe true
          fake.events.count(_ == "abort") should be >= 1
        }
      }

      // The loop above rarely ends near the line, so the success side is put there on purpose: the read has finished, and its result is closed
      // only 500 ms after the deadline, with the timer still armed. An abort in that wait ends it.
      val deadline = 2.seconds
      val started  = System.nanoTime()
      lazy val late: FakeStreamingJdbc = new FakeStreamingJdbc(10, onClose = () => {
        late.abortLatch.await(started + (deadline + 500.millis).toNanos - System.nanoTime(), TimeUnit.NANOSECONDS)
        ()
      })
      val r = read(late, SqlReadCaps.default.copy(deadline = deadline))
      withClue(s"ten instant rows did not finish inside the $deadline deadline: ")(r.isSuccess shouldBe true)
      late.events.count(_ == "abort") shouldBe 0
    }
  }
}
