package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FakeMysqlServer, SqlTestTls}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.sql.{Connection, SQLException, Statement}
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.util.{Success, Try}

/** HEL-2256: GUARDS of driver behaviour. A driver error on the connection a query-timeout cancel opens leaves later query timeouts
 *  working. The error is raised by the connect-time predicate, armed once after the connection is open, so only the cancel's socket
 *  meets it. */
class SqlDriverErrorCancelSpec extends AnyWordSpec with Matchers {

  private val armed = new AtomicBoolean(false)

  private def predicate(address: InetAddress): Boolean =
    if (armed.compareAndSet(true, false)) throw new NoClassDefFoundError("fake driver") else false

  private def open(config: SqlSourceConfig, address: InetAddress): Connection =
    SqlConnectorDriver.connect(config, _ => Success(Array(address)), (_, _) => false, connectIsBlocked = Some(predicate))

  private def timed(statement: Statement, sql: String): (Try[Boolean], Double) = {
    statement.setQueryTimeout(1)
    val started = System.nanoTime()
    val result  = Try(statement.execute(sql))
    (result, (System.nanoTime() - started) / 1e9)
  }

  "a postgresql cancel connection that meets a driver error" should {

    "leave later query timeouts working" in {
      val postgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder())
      try {
        val config = SqlTestTls.insecure(SqlSourceConfig("postgresql", "db.cancel-error.invalid", postgres.getPort, "postgres", "postgres", "postgres", "SELECT 1"))
        val conn   = open(config, InetAddress.getByName("127.0.0.1"))
        try {
          armed.set(true)
          timed(conn.createStatement(), "SELECT pg_sleep(3)")
          armed.get shouldBe false
          val (second, seconds) = timed(conn.createStatement(), "SELECT pg_sleep(8)")
          second.failed.map(_.asInstanceOf[SQLException].getSQLState) shouldBe Success("57014")
          seconds should be < 6.0
        } finally conn.close()
      } finally postgres.close()
    }
  }

  "a mysql cancel connection that meets a driver error" should {

    "fail the statement as an ordinary failure and leave later query timeouts working" in {
      val address = InetAddress.getByName("127.0.0.2")
      val fake    = new FakeMysqlServer(address, stallCap = 3.seconds)
      try {
        val config = SqlTestTls.insecure(SqlSourceConfig("mysql", "db.cancel-error.invalid", fake.port, "db", "user", "pw", "SELECT 1"))
        val conn   = open(config, address)
        try {
          armed.set(true)
          val (first, _) = timed(conn.createStatement(), "SELECT SLEEP(30)")
          armed.get shouldBe false
          first.failed.get shouldBe a[SQLException]
          val (second, seconds) = timed(conn.createStatement(), "SELECT SLEEP(30)")
          second.failed.get.getClass.getSimpleName shouldBe "MySQLTimeoutException"
          seconds should be < 2.5
          fake.killsReceived.map(_.byConnection) should have size 1
        } finally conn.close()
      } finally fake.close()
    }
  }
}
