package com.helio.domain.connectors

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.DataInputStream
import java.net.{InetAddress, Socket}
import java.nio.charset.StandardCharsets.UTF_8
import java.sql.{Connection, DriverManager, SQLException}
import scala.util.Using

import PgWire._

/** HEL-2346: whenever the driver sends a query as ONE statement, a real server reads it as one too. The server is the judge: it refuses to
 *  prepare more than one command, and says so. */
class PgStatementSplitSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
    Using.resource(pg.getPostgresDatabase.getConnection) { admin =>
      admin.createStatement().execute("CREATE DATABASE scs_off")
      admin.createStatement().execute("ALTER DATABASE scs_off SET standard_conforming_strings = off")
      ()
    }
  }

  override def afterAll(): Unit = pg.close()

  private val Nbsp  = "\u00A0"
  private val Times = "\u00D7"

  private val Queries = Seq(
    "SELECT 1",
    "SELECT 1;",
    "SELECT 1 ; ; ",
    "SELECT 1; SELECT 2",
    "SELECT ';' AS a",
    "SELECT \";\" FROM (SELECT 1 AS \";\") t",
    "SELECT $$;$$ AS a",
    "SELECT $q$;$q$ AS a",
    "SELECT E'\\';' AS a",
    "SELECT 'a\\', ' ; SELECT 2 -- '",
    "SELECT 1 -- ; SELECT 2",
    "SELECT 1 /* ; /* ; */ ; */",
    s"SELECT 1 AS x$Nbsp$$a$$ -- $$a$$ ; SELECT 2",
    s"SELECT 1 AS x$Times$$a$$ -- $$a$$ ; SELECT 2",
    s"SELECT 1 AS x$Times$$a$$ ; SELECT 2 -- $$a$$",
    s"SELECT 1 AS ${Times}e'\\'; SELECT 2 -- '",
    "SELECT 1 AS \u00E9$$ ; SELECT 2",
    "SELECT 1 AS x$a$ -- $a$ ; SELECT 2",
    "SELECT {fn ucase(';')} AS a"
  )

  private val TwoCommands = "cannot insert multiple commands"

  private def refusedAsTwo(conn: Connection, query: String): Boolean =
    try {
      Using.resource(conn.prepareStatement(query))(_.execute())
      false
    } catch { case e: SQLException => e.getMessage.contains(TwoCommands) }

  Seq("postgres" -> "on", "scs_off" -> "off").foreach { case (database, setting) =>
    s"With standard_conforming_strings $setting" should {
      "agree with the server on every query the driver sends as one statement" in {
        Using.resource(DriverManager.getConnection(pg.getJdbcUrl("postgres", database))) { conn =>
          val counts  = Queries.map(q => q -> SqlDriverSendCheck.pgSubqueryCount(conn, q))
          val asOne   = counts.collect { case (q, Some(1)) => q }
          val refused = asOne.filter(refusedAsTwo(conn, _))
          asOne.size should be > 8
          refused shouldBe empty
        }
      }
    }
  }

  /** The forms a sync sends of a query (HEL-2279), each with whether it takes a bound value. */
  private def wrapped(query: String, standard: Boolean): Seq[String] =
    SqlCursorQuery.parse(query, "postgresql", Some(SessionModeReading.Known(PgSessionMode(standard)))).toSeq.flatMap { cursor =>
      Seq(cursor.probe, cursor.nulls("a"), cursor.newest("a", 10), cursor.from("a", 10))
    }

  private def refusedAsTwoBound(conn: Connection, query: String): Boolean =
    try {
      Using.resource(conn.prepareStatement(query)) { statement =>
        (1 to statement.getParameterMetaData.getParameterCount).foreach(i => statement.setObject(i, Integer.valueOf(1)))
        statement.execute()
      }
      false
    } catch { case e: SQLException => e.getMessage.contains(TwoCommands) }

  Seq(("postgres", "on", true), ("scs_off", "off", false)).foreach { case (database, setting, standard) =>
    s"A sync's wrapped forms, with standard_conforming_strings $setting" should {
      "be one statement to the server whenever the driver sends them as one" in {
        Using.resource(DriverManager.getConnection(pg.getJdbcUrl("postgres", database))) { conn =>
          val forms = Queries.flatMap(wrapped(_, standard))
          val asOne = forms.filter(form => SqlDriverSendCheck.pgSubqueryCount(conn, form).contains(1))
          asOne.size should be > 30
          asOne.filter(refusedAsTwoBound(conn, _)) shouldBe empty
        }
      }
    }
  }

  /** One Parse of `text`, as the server gets it when a driver does not split it: the text of the server's first error. */
  private def parseAsOne(text: String): String =
    Using.resource(new Socket(InetAddress.getByName("127.0.0.1"), pg.getPort)) { socket =>
      socket.setSoTimeout(10000)
      val out     = socket.getOutputStream
      val in      = new DataInputStream(socket.getInputStream)
      val startup = concat(int4(196608), cstr("user"), cstr("postgres"), cstr("database"), cstr("postgres"), Array[Byte](0))
      def next(): (Char, Array[Byte]) = {
        val kind = in.read().toChar
        kind -> in.readNBytes(in.readInt() - 4)
      }
      out.write(concat(int4(startup.length + 4), startup))
      Iterator.continually(next()).find(_._1 == 'Z')
      out.write(concat(msg('P', concat(cstr(""), cstr(text), int2(0))), msg('S', Array.emptyByteArray)))
      Iterator.continually(next()).takeWhile(_._1 != 'Z').collectFirst { case ('E', body) => new String(body, UTF_8) }.getOrElse("")
    }

  "The split check" should {
    "refuse a text the driver splits in two where Helio's lexer sees one statement" in {
      // A control character before e': to the driver the e belongs to the word before it.
      val query = "SELECT 1 AS x\u0001e'\\'; SELECT 2 -- '"
      Using.resource(DriverManager.getConnection(pg.getJdbcUrl("postgres", "postgres"))) { conn =>
        ReadOnlySqlGuard.check(query, "postgresql") shouldBe Right(())
        SqlDriverSendCheck.pgSubqueryCount(conn, query) shouldBe Some(2)
        SqlDriverSendCheck.check(conn, query, "postgresql", SessionModeReading.Known(PgSessionMode(true))) shouldBe
          Left(ReadOnlySqlGuard.StackedMessage)
      }
    }
  }

  "The server" should {
    "say so when it is given two statements as one" in {
      parseAsOne("SELECT 1; SELECT 2") should include(TwoCommands)
    }
  }
}
