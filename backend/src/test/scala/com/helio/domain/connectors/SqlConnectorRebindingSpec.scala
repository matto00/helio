package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.{AcceptRecordingListener, SqlTestTls}
import com.helio.services.sources.ContentSourceSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import scala.util.{Success, Try}

/** HEL-998: a DNS rebind between the guard's check and the driver's connect must not reach an internal address.
 *  HEL-2088: the driver no longer looks the host up (the connect is pinned to the guard's validated addresses), so the rebind is
 *  expressed with the injected resolver alone: first answer `127.0.0.2` ("public"), every later answer `127.0.0.1` ("internal",
 *  blocked by the predicate). Loopback is the "internal" target, so reaching a listener on it IS the SSRF, not a simulation of it. */
class SqlConnectorRebindingSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var embeddedPostgres: EmbeddedPostgres = _

  override def beforeAll(): Unit =
    embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

  override def afterAll(): Unit =
    if (embeddedPostgres != null) embeddedPostgres.close()

  // HEL-2088 D7: the connect is pinned to the address the resolver returns, so the resolver now answers the loopback address of the
  // local server these cases need to reach; the predicate (not the address's publicness) is what decides admission.
  private val loopbackResolver: String => Try[Array[InetAddress]] =
    _ => Success(Array(InetAddress.getByName("127.0.0.1")))

  private def config(dialect: String, port: Int): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig(dialect, "localhost", port, "postgres", "postgres", "postgres", "SELECT 1"))

  /** HEL-2088 D7: the old cases fed a "public" literal and let the driver's own lookup of `localhost` land on loopback. With no driver lookup
   *  left, the same rebind is expressed with two loopback addresses on one port: 127.0.0.2 is the "public" first answer (admitted by the
   *  predicate), 127.0.0.1 the "internal" address every later lookup would return (blocked by the predicate). The refusal assertion
   *  became "connected only to the pinned address, zero accepts on the internal listener" because pinning removes the second lookup. */
  private def rebindingScenario(dialect: String): Unit = {
    val pinned   = AcceptRecordingListener.start(InetAddress.getByName("127.0.0.2"), 0)
    val internal = AcceptRecordingListener.start(InetAddress.getByName("127.0.0.1"), pinned.port)
    try {
      val calls    = new AtomicInteger(0)
      val resolver = (_: String) => Success(Array(InetAddress.getByName(if (calls.getAndIncrement() == 0) "127.0.0.2" else "127.0.0.1")))
      val result   = Try(SqlConnectorDriver.connect(config(dialect, pinned.port), resolver, (_, a) => a == InetAddress.getByName("127.0.0.1")))
      result.foreach(_.close())
      pinned.awaitAccepted(1) shouldBe true
      calls.get shouldBe 1
      // HEL-1341 D4: sentinel-identified barrier -- nothing but the sentinel was ever accepted on the internal address.
      val (accepted, sentinelPort) = internal.acceptedThroughSentinel()
      accepted shouldBe List(sentinelPort)
    } finally { pinned.close(); internal.close() }
  }

  "SqlConnectorDriver.connect with a rebinding resolver (public first, internal on any later lookup)" should {

    "never reach the internal address for postgresql" in rebindingScenario("postgresql")

    "never reach the internal address for mysql" in rebindingScenario("mysql")
  }

  "the connect-time hook on its own (guard made permissive)" should {

    "refuse loopback for postgresql when only the hook is strict" in {
      val result = Try(
        SqlConnectorDriver.connect(
          config("postgresql", embeddedPostgres.getPort),
          resolveHost      = loopbackResolver,
          isBlocked        = (_, _) => false,
          connectIsBlocked = Some(addr => ContentSourceSupport.isBlockedAddress(addr))
        )
      )
      result.foreach(_.close())
      result.failed.toOption.collect { case e: SqlEgressRefusedException => e } should not be empty
    }

    "refuse loopback for mysql when only the hook is strict, without a connection attempt" in {
      val listener = AcceptRecordingListener.start()
      try {
        val result = Try(
          SqlConnectorDriver.connect(
            config("mysql", listener.port),
            resolveHost      = loopbackResolver,
            isBlocked        = (_, _) => false,
            connectIsBlocked = Some(addr => ContentSourceSupport.isBlockedAddress(addr))
          )
        )
        result.foreach(_.close())
        // HEL-1341 D4: sentinel-identified barrier -- nothing but the sentinel was ever accepted.
        val (accepted, sentinelPort) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinelPort)
        result.failed.toOption.collect { case e: SqlEgressRefusedException => e } should not be empty
      } finally listener.close()
    }

    "connect and run a query when the hook admits the address" in {
      val conn = SqlConnectorDriver.connect(
        config("postgresql", embeddedPostgres.getPort),
        resolveHost      = loopbackResolver,
        isBlocked        = (_, _) => false,
        connectIsBlocked = Some(_ => false)
      )
      try {
        val rs = conn.createStatement().executeQuery("SELECT 1")
        rs.next() shouldBe true
        rs.getInt(1) shouldBe 1
      } finally conn.close()
    }

    "not leak a connect predicate onto the calling thread after connect returns" in {
      EgressConnectGuard.withPredicate(_ => false)(())
      EgressConnectGuard.isBlocked(InetAddress.getLoopbackAddress) shouldBe true
    }
  }

  "database names that try to inject JDBC URL parameters" should {

    "not be able to override the socket factory (refused before any connection)" in {
      val cfg = config("postgresql", embeddedPostgres.getPort).copy(database = "postgres?socketFactory=javax.net.DefaultSocketFactory")
      val ex  = intercept[SqlConfigRefusedException](SqlConnectorDriver.connect(cfg, loopbackResolver, (_, _) => false))
      ex.getMessage should include("database")
    }
  }
}
