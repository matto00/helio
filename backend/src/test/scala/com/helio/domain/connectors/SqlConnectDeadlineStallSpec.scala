package com.helio.domain.connectors

import com.helio.domain.model.SqlTlsMode
import com.helio.domain.model.SqlTlsMode.{Insecure, Verify}
import com.helio.testsupport.{SqlBlackHole, SqlStallServer, TogetherCases, TogetherCasesSupport}
import com.helio.testsupport.SqlStallServer._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._

/** HEL-2256: a server that stops being useful before the connection is open. A read, schema inference and the connection test end at the
 *  one deadline with the message of a failed connection, the server sees the close, and no further connection is made. */
class SqlConnectDeadlineStallSpec extends AnyWordSpec with Matchers with SqlDeadlineSpecSupport with TogetherCasesSupport {

  private val Limit = 1.second
  private val Wait  = Limit + 2500.millis

  private val Both = Seq(Verify, Insecure)

  private val stalls: Seq[(String, Stall, String => Seq[SqlTlsMode])] = Seq(
    ("never sends a byte", Silent, _ => Both),
    ("answers the TLS request, then goes silent", TlsThenSilence, _ => Both),
    ("answers the TLS request, then sends a TLS record slowly", TlsThenSlowRecord, _ => Both),
    ("goes silent in a plaintext login", LoginSilence, _ => Seq(Insecure)),
    ("sends one byte at a time", ByteAtATime, d => if (d == "mysql") Both else Seq(Insecure))
  )

  private def timed(took: FiniteDuration): Unit = {
    took should be >= Limit * 9 / 10
    took should be < Wait
    ()
  }

  private val CaseLimit = 30.seconds

  for (dialect <- Seq("postgresql", "mysql"); (name, stall, modes) <- stalls) {
    // One group per dialect and stall: three cases per mode, six at most.
    val group = new TogetherCases(CaseLimit)
    for (mode <- modes(dialect)) {
      s"a $dialect (${mode.wire}) server that $name" should {

        def withServer[T](body: SqlStallServer => T): T = {
          val server = new SqlStallServer(dialect, stall)
          try body(server)
          finally server.close()
        }

        def closedOnce(server: SqlStallServer): Unit = {
          server.clientClosed(2.seconds) shouldBe true
          Thread.sleep(150)
          server.accepted shouldBe 1
          ()
        }

        "end a read at the deadline and release the rows claim".startedWith(group)(withServer { server =>
          val (rows, claim) = newClaim()
          val (result, took) = bounded(Wait)(SqlDeadlineSeam.read(config(dialect, server.port, mode), Limit, resolveLoopback, claim))
          result shouldBe Left(ReadFailed)
          timed(took)
          closedOnce(server)
          rows.inUse shouldBe 0L
        })

        "end schema inference at the deadline".startedWith(group)(withServer { server =>
          val (rows, claim) = newClaim()
          val (result, took) = bounded(Wait)(SqlDeadlineSeam.infer(config(dialect, server.port, mode), Limit, resolveLoopback, claim))
          result shouldBe Left(ReadFailed)
          timed(took)
          closedOnce(server)
          rows.inUse shouldBe 0L
        })

        "end a connection test at the deadline".startedWith(group)(withServer { server =>
          val (result, took) = bounded(Wait)(SqlDeadlineSeam.test(config(dialect, server.port, mode), Limit, resolveLoopback))
          result shouldBe Left(ConnectionFailed)
          timed(took)
          closedOnce(server)
        })
      }
    }
  }

  for (dialect <- Seq("postgresql", "mysql")) {
    val group = new TogetherCases(CaseLimit)
    s"a $dialect TCP connect that never completes" should {

      def withHole[T](body: SqlBlackHole => T): T = {
        val hole = new SqlBlackHole()
        try body(hole)
        finally hole.close()
      }

      "end a read at the deadline and release the rows claim".startedWith(group)(withHole { hole =>
        val (rows, claim) = newClaim()
        val (result, took) = bounded(Wait)(SqlDeadlineSeam.read(config(dialect, hole.port, Verify), Limit, resolveLoopback, claim))
        result shouldBe Left(ReadFailed)
        timed(took)
        rows.inUse shouldBe 0L
      })

      "end schema inference at the deadline".startedWith(group)(withHole { hole =>
        val (_, claim) = newClaim()
        val (result, took) = bounded(Wait)(SqlDeadlineSeam.infer(config(dialect, hole.port, Verify), Limit, resolveLoopback, claim))
        result shouldBe Left(ReadFailed)
        timed(took)
      })

      "end a connection test at the deadline".startedWith(group)(withHole { hole =>
        val (result, took) = bounded(Wait)(SqlDeadlineSeam.test(config(dialect, hole.port, Verify), Limit, resolveLoopback))
        result shouldBe Left(ConnectionFailed)
        timed(took)
      })
    }
  }
}
