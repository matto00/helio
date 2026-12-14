package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.domain.connectors.SqlHostSeamMysqlCancelSpec.Outcome
import com.helio.testsupport.{AcceptRecordingListener, FakeMysqlServer, SqlTestTls}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{BindException, InetAddress, ServerSocket, UnknownHostException}
import java.sql.SQLException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.regex.Pattern
import scala.jdk.CollectionConverters._
import scala.util.{Failure, Success, Try}

/** HEL-2101: the END-TO-END proof of HEL-2088 D5 for MySQL. A real Connector/J query timeout against a fake MySQL server makes the driver open
 *  its cancel connection (`CancelQueryTaskImpl`: a new thread, a new `NativeSession` over the same `PropertySet`, a full connect, then
 *  `KILL QUERY <id>`). The host is a `.invalid` name that only the injected resolver maps (to `127.0.0.2`), so no real DNS can answer it; a
 *  `127.0.0.1` listener on the same port is the decoy a cancel connection that went elsewhere would reach.
 *
 *  The scenario runs once and everything is snapshotted before the fake and the decoy are closed (in `finally`, by exact reference); each test
 *  then asserts ONE fact of it, so a mutation reddens exactly the facts it breaks instead of the first one. */
class SqlHostSeamMysqlCancelSpec extends AnyWordSpec with Matchers {

  private val validated = InetAddress.getByName("127.0.0.2")
  private val decoyAddr = InetAddress.getByName("127.0.0.1")
  private val host      = "db.cancel-e2e.invalid"

  /** Live JVM threads of THIS scenario's fake only (its `threadTag`), so another spec's fake can never redden this check. */
  private def liveFakeThreads(threadTag: String): List[String] = {
    val own = (Pattern.quote(threadTag) + """-(accept|session-\d+)""").r
    Thread.getAllStackTraces.keySet.asScala.filter(_.isAlive).map(_.getName).filter(own.matches).toList
  }

  /** The port is free again: a new server socket binds exactly `127.0.0.2:port`, then closes. */
  private def rebindable(port: Int): Try[Unit] = Try {
    val again = new ServerSocket(port, 1, validated)
    again.close()
  }

  /** A fake on `127.0.0.2:p` and a decoy listener on `127.0.0.1:p` for the same `p` (bounded retry if the decoy's port is taken). */
  private def pair(attempts: Int = 10): (FakeMysqlServer, AcceptRecordingListener) = {
    val fake = new FakeMysqlServer(validated)
    Try(AcceptRecordingListener.start(decoyAddr, fake.port)) match {
      case Success(decoy)                            => (fake, decoy)
      case Failure(_: BindException) if attempts > 1 => fake.close(); pair(attempts - 1)
      case Failure(e)                                => fake.close(); throw e
    }
  }

  private def runScenario(): Outcome = {
    val (fake, decoy) = pair()
    val port          = fake.port
    val tag           = fake.threadTag
    val observed      = try drive(fake, decoy) finally { decoy.close(); fake.close() }
    observed.copy(liveFakeThreads = liveFakeThreads(tag), rebind = rebindable(port))
  }

  private def drive(fake: FakeMysqlServer, decoy: AcceptRecordingListener): Outcome = {
    val asked   = new ConcurrentLinkedQueue[String]()
    val resolve = (h: String) => { asked.add(h); if (h == host) Success(Array(validated)) else Failure(new UnknownHostException(h)) }
    val cfg     = SqlTestTls.insecure(SqlSourceConfig("mysql", host, fake.port, "db", "user", "pw", "SELECT 1"))
    val conn    = SqlConnectorDriver.connect(cfg, resolve, (_, _) => false)
    val (timeout, seconds) =
      try {
        val stmt = conn.createStatement()
        stmt.setQueryTimeout(1)
        val started = System.nanoTime()
        val result  = Try(stmt.execute("SELECT SLEEP(30)")).map(_ => ())
        (result, (System.nanoTime() - started) / 1e9)
      } finally conn.close()
    fake.await(2, 1)
    Outcome(timeout, seconds, fake.sessions, fake.killsReceived, decoy.acceptedThroughSentinel(), asked.asScala.toList)
  }

  private lazy val outcome = runScenario()

  "a real MySQL query timeout through a fake .invalid host" should {

    "fire as Connector/J's timeout, long before the fake's stall cap" in {
      val failure = outcome.timeout.failed.get
      failure shouldBe a[SQLException]
      failure.getClass.getSimpleName shouldBe "MySQLTimeoutException"
      outcome.seconds should be < 8.0
    }

    "open exactly two connections, the original and the cancel one, both on the resolver-approved address" in {
      outcome.sessions.map(_.id) shouldBe List(1, 2)
      // GUARD, not a proof: the fake binds ONLY 127.0.0.2, so an accepted socket's local address is 127.0.0.2 by construction and no behaviour of
      // the code under test can turn this red. It documents the bind invariant (it would NOT catch a wildcard bind: a correct cancel still arrives
      // on 127.0.0.2). What proves the pinned address are the session ids above, the KILL ids below, the decoy and the resolver cases.
      outcome.sessions.map(_.local) shouldBe List(validated, validated)
    }

    "send KILL QUERY for the original connection's id on the cancel connection, which arrived on the approved address" in {
      outcome.kills.map(k => (k.byConnection, k.target)) shouldBe List((2, 1))
      // GUARD, not a proof: same bind invariant as above (the fake's only listener is 127.0.0.2), unfailable by any mutation of the code under test.
      outcome.kills.map(_.local) shouldBe List(validated)
    }

    "reach nothing on the same port of 127.0.0.1" in {
      val (accepted, sentinel) = outcome.decoyAccepted
      accepted shouldBe List(sentinel)
    }

    "resolve only the configured name, exactly once (the cancel session does no lookup of its own)" in {
      outcome.resolverAsked shouldBe List(host)
    }

    "leave no fake accept or session thread alive after close, and its port bindable again" in {
      outcome.liveFakeThreads shouldBe Nil
      outcome.rebind shouldBe Success(())
    }
  }
}

object SqlHostSeamMysqlCancelSpec {

  /** Everything the one scenario observed, snapshotted so the fake can be closed before any assertion runs (a companion member, not nested in
   *  the spec class, so a case-class type test has no outer reference to check). */
  final case class Outcome(
      timeout: Try[Unit],
      seconds: Double,
      sessions: List[FakeMysqlServer.Session],
      kills: List[FakeMysqlServer.Kill],
      decoyAccepted: (List[Int], Int),
      resolverAsked: List[String],
      // Observed AFTER the fake and the decoy were closed.
      liveFakeThreads: List[String] = Nil,
      rebind: Try[Unit] = Success(())
  )
}
