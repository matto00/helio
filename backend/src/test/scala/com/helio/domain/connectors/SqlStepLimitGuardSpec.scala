package com.helio.domain.connectors

import com.helio.testsupport.{FakeMysqlLogin, FakeMysqlServer}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.SQLException
import scala.concurrent.duration._
import scala.util.Try

/** HEL-2264: GUARDS of what the step limit must not touch: the query, its fetches, a statement's own timeout and a healthy pooled
 *  connection. */
class SqlStepLimitGuardSpec extends AnyWordSpec with Matchers with SqlStepSpecSupport {

  private val Step = 700.millis

  // Before the first row and between rows, 2 s in all: longer than both injected limits.
  private val Slow    = "SELECT pg_backend_pid() AS v, pg_sleep(0.25)::text AS slept FROM generate_series(1, 8)"
  private def limits  = caps(1500.millis, Step).copy(fetchRows = 1)

  "a query and fetches longer than the step and connect limits" should {

    "succeed on a new postgresql connection" in {
      val (_, claim) = newClaim()
      val (result, took) = bounded(9.seconds)(
        SqlConnectorDriver.execute(configFor("postgresql", postgres.getPort, Slow), 10, resolveLoopback, SqlDeadlineSeam.admit, limits, claim = claim))
      result.map(_.size) shouldBe Right(8)
      took should be > 2.seconds - 100.millis
    }

    "succeed on a pooled postgresql connection, new and then reused" in {
      val registry = pooledRegistry(limits)
      try {
        def once() = bounded(9.seconds)(SqlConnectorDriver.executePooled(
          sourceOf(configFor("postgresql", postgres.getPort, Slow)), 10, resolveLoopback, SqlDeadlineSeam.admit, registry, limits, claim = newClaim()._2))._1
        val first = once()
        first.map(_.size) shouldBe Right(8)
        once().map(_.map(_("v"))) shouldBe first.map(_.map(_("v")))
      } finally registry.closeAll()
    }

    "succeed on a mysql connection" in {
      val server = new FakeMysqlServer(loopback, login = Some(new FakeMysqlLogin.NativePassword("pw")), slowAnswer = Some(1.second))
      try {
        val (_, claim) = newClaim()
        val (result, took) = bounded(9.seconds)(SqlConnectorDriver.execute(
          configFor("mysql", server.port, "SELECT slow_answer FROM t"), 10, resolveLoopback, SqlDeadlineSeam.admit, caps(1500.millis, Step), claim = claim))
        result.map(_.size) shouldBe Right(1)
        took should be > 2.seconds - 100.millis
      } finally server.close()
    }
  }

  "a statement's own timeout" should {

    "still reach a postgresql server's cancel" in {
      val conn = open(configFor("postgresql", postgres.getPort), caps(5.seconds, Step))
      try {
        val statement = conn.createStatement()
        statement.setQueryTimeout(1)
        Try(statement.execute("SELECT pg_sleep(8)")).failed.map(_.asInstanceOf[SQLException].getSQLState).get shouldBe "57014"
      } finally conn.close()
    }

    "still reach a mysql server's cancel" in {
      val server = new FakeMysqlServer(loopback, stallCap = 5.seconds)
      try {
        val conn = open(configFor("mysql", server.port), caps(5.seconds, Step))
        try {
          val statement = conn.createStatement()
          statement.setQueryTimeout(1)
          Try(statement.execute("SELECT SLEEP(30)")).isFailure shouldBe true
          server.killsReceived.map(_.target) shouldBe List(1)
        } finally conn.close()
      } finally server.close()
    }
  }
}
