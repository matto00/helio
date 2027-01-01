package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.management.ManagementFactory
import java.sql.{Connection, DriverManager, SQLException, Statement}
import java.util.Properties

import PgWire._

/** HEL-2346: what the driver holds for the parts of an answer, measured, against the weights the stream counts them at. The figure
 *  measured is the growth of the used heap while the answer is held, so strings the driver holds softly are in it. */
class PgAnswerWeightsSpec extends AnyWordSpec with Matchers {

  private val memory = ManagementFactory.getMemoryMXBean

  private def used(): Long = {
    (1 to 2).foreach { _ =>
      System.gc()
      Thread.sleep(10)
    }
    memory.getHeapMemoryUsage.getUsed
  }

  private def connect(port: Int): Connection = {
    val props = new Properties()
    Seq("user" -> "someuser", "password" -> "somepassword", "sslmode" -> "disable", "gssEncMode" -> "disable", "preferQueryMode" -> "simple")
      .foreach { case (k, v) => props.setProperty(k, v) }
    DriverManager.getConnection(s"jdbc:postgresql://127.0.0.1:$port/postgres", props)
  }

  /** The heap held after `reply` to one query, while the statement and its result or failure are held. */
  private def held(reply: Array[Byte]): Long = {
    def run(bytes: Array[Byte])(measure: => Long): Long = {
      val server = new PgScriptedServer(PgScript(PgScriptedAnswer(NoData, Array.emptyByteArray), simple = bytes))
      try {
        val conn = connect(server.port)
        try {
          val before                = used()
          val statement: Statement  = conn.createStatement()
          var failure: SQLException = null
          try { statement.execute("SELECT 1"); () }
          catch { case e: SQLException => failure = e }
          val after = measure
          // Both stay reachable until here.
          statement.isClosed shouldBe false
          Option(failure).foreach(_.getMessage)
          after - before
        } finally conn.close()
      } finally server.close()
    }
    run(reply)(used()) // classes and caches that load once
    run(reply)(used())
  }

  private def within(name: String, reply: Array[Byte], weight: Long) = {
    val measured = held(reply)
    info(f"$name: held $measured%,d, counted $weight%,d")
    println(f"PG-WEIGHT $name: held $measured%,d counted $weight%,d")
    measured should be <= weight
  }

  private def repeated(count: Int)(part: Int => Array[Byte]): Array[Byte] = concat((1 to count).map(part): _*)

  private def size(message: Array[Byte]): Long = message.length - 1L

  "The weight of kept messages" should {
    import PgAnswerLimits._

    "cover command results" in {
      val message = command("UPDATE 1")
      within("command result", repeated(5000)(_ => message), 5000 * (KeptStatedBytes + KeptPerByte * size(message)))
    }

    "cover row descriptions and their columns" in {
      Seq(1 -> 1000, 100 -> 100).foreach { case (columns, count) =>
        val description = rowDescription((1 to columns).map(i => column(s"column_number_$i")): _*)
        val done        = command("SELECT 0")
        val weight = count * (KeptStatedBytes + KeptPerByte * size(description) + KeptColumnBytes * columns +
          KeptStatedBytes + KeptPerByte * size(done))
        within(s"row description of $columns columns", repeated(count)(_ => concat(description, done)), weight)
      }
    }

    "cover errors and their parts" in {
      val short = error("no")
      val long  = error("e" * 50000)
      val parts = msg('E', concat((1 to 200).map(i => cstr(s"${('a' + i % 20).toChar}x")) :+ Array[Byte](0): _*))
      Seq(("short error", short, 2000, 4), ("long error", long, 40, 4), ("error of many parts", parts, 200, 201)).foreach {
        case (name, message, count, zeros) =>
          within(name, repeated(count)(_ => message), count * (KeptStatedBytes + KeptErrorPerByte * size(message) + KeptErrorPartBytes * zeros))
      }
    }
  }

  "The weight of rows" should {
    "cover rows and cells beside the cells' own bytes" in {
      Seq((0, 0, 20000), (1, 0, 20000), (10, 1, 5000), (10, 9, 5000), (1664, 1, 100)).foreach { case (cells, length, count) =>
        val message     = row(Seq.fill(cells)(text("a" * length)): _*)
        val description = rowDescription((1 to cells).map(i => column(s"c$i")): _*)
        val reply       = concat(description, repeated(count)(_ => message), command(s"SELECT $count"))
        val weight = count * (PgAnswerLimits.RowBytes + PgAnswerLimits.ColumnBytes * cells + cells.toLong * length)
        within(s"$count rows of $cells cells of $length bytes", reply, weight + 500000) // and the row description
      }
    }
  }

  "The weight of settings" should {
    "cover each new setting" in {
      Seq(1 -> 1500, 2000 -> 100).foreach { case (length, count) =>
        val messages = (1 to count).map(i => setting(f"helio_setting_$i%05d", "v" * length))
        val weight   = messages.map(m => PgAnswerLimits.SettingBytes + PgAnswerLimits.SettingPerByte * size(m)).sum
        within(s"$count settings of $length characters", concat(messages: _*), weight)
      }
    }
  }
}
