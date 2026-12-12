package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.testsupport.{AcceptRecordingListener, SqlTestTls}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{InetAddress, UnknownHostException}
import java.util.concurrent.atomic.AtomicInteger
import scala.util.{Failure, Success, Try}

/** HEL-2088 D6 (a), (c), (e), (g): SQL host resolution runs through the injected resolver seam.
 *  Hosts are `.invalid` names (RFC 6761: no system resolver can ever answer them), so any outcome
 *  that reaches a listener proves the destination came from the fake resolver, never a driver lookup.
 *  Every listener binds loopback (127.0.0.x); no spec opens a TCP connection to a non-loopback address. */
class SqlHostSeamSpec extends AnyWordSpec with Matchers {

  private val dialects = Seq("postgresql", "mysql")

  private def addr(s: String): InetAddress = InetAddress.getByName(s)

  private def cfg(dialect: String, host: String, port: Int): SqlSourceConfig =
    SqlTestTls.insecure(SqlSourceConfig(dialect, host, port, "appdb", "someuser", "somepassword", "SELECT 1"))

  /** Two listeners on the SAME port: the wanted address and a decoy on 127.0.0.1. */
  private def sameportPair(wanted: String): (AcceptRecordingListener, AcceptRecordingListener) = {
    val a = AcceptRecordingListener.start(addr(wanted), 0)
    val b = Try(AcceptRecordingListener.start(addr("127.0.0.1"), a.port))
    b.fold(e => { a.close(); throw e }, decoy => (a, decoy))
  }

  private def refusedByEgress(r: Try[_]): Boolean =
    r.failed.toOption.exists(_.isInstanceOf[SqlEgressRefusedException])

  dialects.foreach { dialect =>
    s"$dialect through the injected resolver" should {

      "reach the loopback address the fake resolver returned for a .invalid host, and not the same-port 127.0.0.1 listener (a)" in {
        val (wanted, decoy) = sameportPair("127.0.0.2")
        try {
          val calls    = new AtomicInteger(0)
          val resolver = (h: String) => { calls.incrementAndGet(); Success(Array(addr("127.0.0.2"))) }
          val result   = Try(SqlConnectorDriver.connect(cfg(dialect, "db.seam-a.invalid", wanted.port), resolver, (_, _) => false))
          result.foreach(_.close())
          wanted.awaitAccepted(1) shouldBe true
          calls.get shouldBe 1
          val (decoyAccepted, sentinel) = decoy.acceptedThroughSentinel()
          decoyAccepted shouldBe List(sentinel)
        } finally { wanted.close(); decoy.close() }
      }

      "call a rebinding resolver once per connect and never reach the internal listener (c)" in {
        val (wanted, internal) = sameportPair("127.0.0.2")
        try {
          val calls = new AtomicInteger(0)
          // First answer: the "public" 127.0.0.2; every later answer: the internal 127.0.0.1.
          val resolver  = (h: String) => Success(Array(addr(if (calls.getAndIncrement() == 0) "127.0.0.2" else "127.0.0.1")))
          val isBlocked = (_: String, a: InetAddress) => a == addr("127.0.0.1")
          val result    = Try(SqlConnectorDriver.connect(cfg(dialect, "db.seam-c.invalid", wanted.port), resolver, isBlocked))
          result.foreach(_.close())
          wanted.awaitAccepted(1) shouldBe true
          calls.get shouldBe 1
          val (internalAccepted, sentinel) = internal.acceptedThroughSentinel()
          internalAccepted shouldBe List(sentinel)
        } finally { wanted.close(); internal.close() }
      }

      "still connect to an IPv4 literal host (e)" in {
        val (wanted, decoy) = sameportPair("127.0.0.2")
        try {
          val result = Try(SqlConnectorDriver.connect(cfg(dialect, "127.0.0.2", wanted.port), h => Success(Array(addr(h))), (_, _) => false))
          result.foreach(_.close())
          wanted.awaitAccepted(1) shouldBe true
          val (decoyAccepted, sentinel) = decoy.acceptedThroughSentinel()
          decoyAccepted shouldBe List(sentinel)
        } finally { wanted.close(); decoy.close() }
      }

      "refuse an unresolvable fake name without any connection" in {
        val listener = AcceptRecordingListener.start()
        try {
          val result = Try(SqlConnectorDriver.connect(cfg(dialect, "db.seam-none.invalid", listener.port), _ => Failure(new UnknownHostException("fake")), (_, _) => false))
          refusedByEgress(result) shouldBe true
          val (accepted, sentinel) = listener.acceptedThroughSentinel()
          accepted shouldBe List(sentinel)
        } finally listener.close()
      }
    }
  }

  "postgresql through the injected resolver" should {
    "still connect to a bracketed IPv6 literal host (e)" in {
      val ipv6 = Try(AcceptRecordingListener.start(addr("::1"), 0))
      assume(ipv6.isSuccess, "IPv6 loopback unavailable in this environment")
      val listener = ipv6.get
      try {
        val result = Try(SqlConnectorDriver.connect(cfg("postgresql", "[::1]", listener.port), _ => Success(Array(addr("::1"))), (_, _) => false))
        result.foreach(_.close())
        listener.awaitAccepted(1) shouldBe true
      } finally listener.close()
    }
  }

  "mysql failover through the injected resolver" should {
    "try the next validated address, in the resolver's order, when the first refuses the connection (g)" in {
      val (second, decoy) = sameportPair("127.0.0.2")
      try {
        // Two hostname-bearing addresses (as InetAddress.getAllByName would hand the driver); 127.0.0.3 has no listener on this port.
        val host     = "db.seam-g.invalid"
        val first    = InetAddress.getByAddress(host, Array[Byte](127, 0, 0, 3))
        val next     = InetAddress.getByAddress(host, Array[Byte](127, 0, 0, 2))
        val result   = Try(SqlConnectorDriver.connect(cfg("mysql", host, second.port), _ => Success(Array(first, next)), (_, _) => false))
        result.foreach(_.close())
        second.awaitAccepted(1) shouldBe true
        val (decoyAccepted, sentinel) = decoy.acceptedThroughSentinel()
        decoyAccepted shouldBe List(sentinel)
      } finally { second.close(); decoy.close() }
    }
  }
}
