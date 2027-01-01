package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{DataSourceId, SqlSource, SqlSourceConfig, SqlTlsMode, UserId}
import com.helio.testkit.TempDirectorySupport
import com.sun.management.ThreadMXBean
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.lang.management.ManagementFactory
import java.net.InetAddress
import java.sql.Connection
import java.time.Instant
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

import PgWire._

/** HEL-2346: the sizes a PostgreSQL source's answer states are checked before it is read, through [[SqlConnectorDriver]], against a
 *  scripted server on 127.0.0.1 with small limits. */
class PgAnswerServerSpec extends AnyWordSpec with Matchers with TempDirectorySupport {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Query  = "SELECT v FROM t"
  private val Failed = "SQL execution failed"
  private val KiB    = 1024
  private val MiB    = 1024 * 1024

  private val resolveLocal: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val admitAll: (String, InetAddress) => Boolean       = (_, _) => false

  private lazy val cert = SqlTlsTestCerts.mint(newTempDir("helio-pg-answer-"), "pg-answer", "localhost", "dns:localhost,ip:127.0.0.1")

  private val OneText     = rowDescription(column("v"))
  private val TwoRows     = concat(row(text("a")), row(text("b")), command("SELECT 2"))
  private val Ordinary    = PgScript(PgScriptedAnswer(OneText, TwoRows))
  private val BigNotice   = notice("x" * (2 * MiB))
  private val LargeValue  = "v" * (2 * MiB)

  private def answering(description: Array[Byte], rows: Array[Byte]) = PgScript(PgScriptedAnswer(description, rows))

  private def config(port: Int, mode: SqlTlsMode = SqlTlsMode.Insecure) =
    SqlSourceConfig("postgresql", "localhost", port, "postgres", "someuser", "somepassword", Query, tlsMode = mode)

  private def withServer[T](server: PgScriptedServer)(body: PgScriptedServer => T): T =
    try body(server)
    finally server.close()

  private def read(script: PgScript, caps: SqlReadCaps = SqlReadCaps.default, tls: Option[SqlTlsMode] = None): Either[String, Int] = {
    val server = new PgScriptedServer(Seq(script), tls.map(_ => cert.serverContext))
    withServer(server) { s =>
      val mode  = tls.getOrElse(SqlTlsMode.Insecure)
      val trust = tls.filter(_ == SqlTlsMode.Verify).map(_ => cert.testTrust)
      val open  = () => SqlConnectorDriver.connect(config(s.port, mode), resolveLocal, admitAll, caps = caps, testTrustStore = trust)
      val done  = SqlConnectorDriver.readOn(config(s.port, mode), 100000, caps, null, SqlRowsClaim.default)(open)
      Try(Await.result(done, 30.seconds)).get.map(_.size).left.map(SqlFailureMessage(_))
    }
  }

  private val Transports: Seq[(String, Option[SqlTlsMode])] =
    Seq("plain" -> None, "TLS, insecure" -> Some(SqlTlsMode.Insecure), "TLS, verify" -> Some(SqlTlsMode.Verify))

  Transports.foreach { case (transport, tls) =>
    s"A PostgreSQL answer ($transport)" should {

      "be read when every size fits" in {
        read(Ordinary, tls = tls) shouldBe Right(2)
      }

      "end the read when a message before login is over the limit" in {
        read(Ordinary.copy(login = setting("application_name", "a" * (300 * KiB))), tls = tls) shouldBe Left(Failed)
      }

      "end the read when a row's cells do not fill its stated size" in {
        val longer = stated('D', 4 + 2 + 5 + 64, concat(int2(1), text("a"), notice("y" * 40).take(64)))
        read(answering(OneText, concat(longer, command("SELECT 1"))), tls = tls) shouldBe Left(Failed)
      }

      "be read when long notices arrive before login and among the rows" in {
        val script = answering(OneText, concat(BigNotice, row(text("a")), BigNotice, command("SELECT 1"))).copy(login = BigNotice)
        read(script, tls = tls) shouldBe Right(1)
      }
    }
  }

  "A PostgreSQL answer's sizes" should {

    "be checked against the content of a row description" in {
      val body  = concat(int2(1), column("v"))
      val trail = notice("z")
      val longer = stated('T', 4 + body.length + trail.length, concat(body, trail))
      read(answering(longer, TwoRows)) shouldBe Left(Failed)
    }

    "end the read for a message over 1 MiB that is not a row" in {
      read(answering(OneText, concat(row(text("a")), command("SELECT " + "1" * (MiB + 10))))) shouldBe Left(Failed)
    }

    "end the read when the settings total is over the limit" in {
      val many = concat((1 to 8).map(i => setting(s"helio_$i", "s" * (40 * KiB))): _*)
      read(Ordinary.copy(login = many)) shouldBe Left(Failed)
    }

    "end a batch of empty rows with the fetch limit message" in {
      val caps  = SqlReadCaps.default.copy(fetchRows = 2, fetchBufferBytes = MiB)
      val empty = row()
      val rows  = concat(Array.fill(3000)(empty) :+ command("SELECT 3000"): _*)
      read(answering(rowDescription(), rows), caps) shouldBe Left(SourceReadLimits.sqlPostgresFetchMessage(MiB))
    }

    "end a batch over the fetch limit with the same message as before" in {
      val caps = SqlReadCaps.default.copy(fetchBufferBytes = 64 * KiB)
      val rows = concat(row(text("a" * (40 * KiB))), row(text("b" * (40 * KiB))), command("SELECT 2"))
      read(answering(OneText, rows), caps) shouldBe Left(SourceReadLimits.sqlPostgresFetchMessage(64 * KiB))
    }

    "leave a reply to a function call, which Helio never makes, to the driver" in {
      val reply = msg('V', concat(int4(1), Array[Byte]('1')))
      read(answering(OneText, concat(reply, command("SELECT 1")))) shouldBe Left(Failed)
    }

    "end with the generic message for a number cell longer than any number Helio reads" in {
      val described = rowDescription(column("v", oid = 20))
      read(answering(described, concat(row(text("1" * 40)), command("SELECT 1")))) shouldBe Left(Failed)
    }

    "keep an array column as text" in {
      val binary = rowDescription(column("v", oid = 1007, format = 1))
      read(answering(binary, concat(row(cell(Array.fill[Byte](12)(0))), command("SELECT 1")))) shouldBe Left(Failed)
    }

    "hold a number column to a number's length" in {
      val described = rowDescription(column("v", oid = Int4Oid))
      read(answering(described, concat(row(text("0" * 21 + "1")), command("SELECT 1")))) shouldBe Left(Failed)
    }
  }

  "A cell stating more than its row holds" should {
    val threads = ManagementFactory.getThreadMXBean.asInstanceOf[ThreadMXBean]
    def allocated(body: => Any): Long = {
      val before = threads.getCurrentThreadAllocatedBytes
      Try(body)
      threads.getCurrentThreadAllocatedBytes - before
    }

    Transports.foreach { case (transport, tls) =>
      s"be refused before the driver reads it ($transport)" in {
        val row    = stated('D', 4 + 2 + 4 + 1, concat(int2(1), int4(4 * MiB), Array[Byte]('a')))
        val script = PgScript(PgScriptedAnswer(OneText, row, hangUp = true))
        withServer(new PgScriptedServer(Seq(script), tls.map(_ => cert.serverContext))) { s =>
          val mode  = tls.getOrElse(SqlTlsMode.Insecure)
          val trust = tls.filter(_ == SqlTlsMode.Verify).map(_ => cert.testTrust)
          def query(): Unit = {
            val conn = SqlConnectorDriver.connect(config(s.port, mode), resolveLocal, admitAll, testTrustStore = trust)
            try { conn.prepareStatement(Query).executeQuery(); () }
            finally conn.close()
          }
          allocated(query()) // class loading and the TLS context are not what is measured
          allocated(query()) should be < (3L * MiB)
        }
      }
    }
  }

  "A connection test" should {
    def test(script: PgScript): Either[String, Unit] = withServer(new PgScriptedServer(script)) { s =>
      Await.result(SqlConnectorDriver.testConnection(config(s.port), ConnectorResolveContext.Internal, resolveLocal, admitAll, SqlReadCaps.default), 30.seconds)
    }
    "answer SQL connection failed for a row over 1 MiB" in {
      test(answering(OneText, concat(row(text(LargeValue)), command("SELECT 1")))) shouldBe Left("SQL connection failed")
    }
    "succeed for a row within it" in {
      test(answering(OneText, concat(row(text("a" * (512 * KiB))), command("SELECT 1")))) shouldBe Right(())
    }
  }

  "A pooled PostgreSQL source" should {
    def source(port: Int) = SqlSource(DataSourceId("s-pg-answer"), "orders", UserId("u-pg-answer"), Instant.now(), Instant.now(), config(port))
    final class Recording {
      val made = ArrayBuffer.empty[Connection]
      val registry = new SqlPoolRegistry(opener = (c, r, b) => { val conn = SqlConnectorDriver.connect(c, r, b); made.synchronized(made += conn); conn })
    }
    def pooled(port: Int, rec: Recording): Either[String, Int] =
      Await.result(SqlConnectorDriver.executePooled(source(port), 100, resolveLocal, admitAll, rec.registry), 30.seconds).map(_.size)

    "keep no notice on a connection it reads again" in {
      val script = Ordinary.copy(login = concat(notice("at login"), notice("again")), atEnd = notice("at the end"))
      withServer(new PgScriptedServer(script)) { s =>
        val rec = new Recording
        pooled(s.port, rec) shouldBe Right(2)
        pooled(s.port, rec) shouldBe Right(2)
        rec.made.size shouldBe 1
        Option(rec.made.head.getWarnings) shouldBe None
      }
    }

    "close a refused connection and read again on a new one" in {
      val refused = answering(OneText, concat(row(text("a")), command("SELECT " + "1" * (MiB + 10))))
      withServer(new PgScriptedServer(Seq(refused, Ordinary))) { s =>
        val rec = new Recording
        pooled(s.port, rec) shouldBe Left(Failed)
        rec.made.head.isClosed shouldBe true
        pooled(s.port, rec) shouldBe Right(2)
        rec.made.size shouldBe 2
      }
    }
  }
}
