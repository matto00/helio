package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._

/** HEL-2264: a server that stops answering on an open connection, at each step of a read. Every step limit here is injected. */
class SqlStepLimitReadSpec extends AnyWordSpec with Matchers with SqlStepSpecSupport {

  private val Step = 800.millis

  "a mysql server that goes silent during session setup" should {
    "fail the read, close the connection and give the rows claim back" in behindProxy("mysql") { (proxy, _) =>
      proxy.silenceOn("SELECT @@SESSION\\.sql_mode")
      val (rows, claim) = newClaim()
      val (result, _) = bounded(4.seconds)(
        SqlConnectorDriver.execute(configFor("mysql", proxy.port), 10, resolveLoopback, SqlDeadlineSeam.admit, caps(5.seconds, Step), claim = claim))
      result shouldBe Left(ReadFailed)
      proxy.clientClosed(0, 1.second) shouldBe true
      rows.inUse shouldBe 0L
    }
  }

  "a mysql server that goes silent after the last row" should {
    "leave the read its rows" in behindProxy("mysql") { (proxy, server) =>
      proxy.silenceOn("net_write_timeout=60(?!0)")
      val (rows, claim) = newClaim()
      val (result, _) = bounded(4.seconds)(
        SqlConnectorDriver.execute(configFor("mysql", proxy.port), 10, resolveLoopback, SqlDeadlineSeam.admit, caps(5.seconds, Step), claim = claim))
      result.map(_.size) shouldBe Right(1)
      server.get.queriesReceived.map(_._2).count(_.endsWith("net_write_timeout=600")) shouldBe 1
      proxy.clientClosed(0, 1.second) shouldBe true
      rows.inUse shouldBe 0L
    }
  }

  Seq("postgresql" -> "ROLLBACK", "mysql" -> "(?i)rollback").foreach { case (dialect, marker) =>
    s"a $dialect server that goes silent on the rollback of an unpooled read" should {
      "leave the read its rows, and the connection is closed" in behindProxy(dialect) { (proxy, _) =>
        proxy.silenceOn(marker)
        val (rows, claim) = newClaim()
        val (result, _) = bounded(5.seconds)(
          SqlConnectorDriver.execute(configFor(dialect, proxy.port), 10, resolveLoopback, SqlDeadlineSeam.admit, caps(5.seconds, Step), claim = claim))
        result.map(_.size) shouldBe Right(1)
        proxy.clientClosed(0, 1.second) shouldBe true
        rows.inUse shouldBe 0L
      }
    }
  }

  "a pooled postgresql connection" should {

    def read(proxyPort: Int, registry: SqlPoolRegistry, claim: SqlRowsClaim, limits: SqlReadCaps) =
      SqlConnectorDriver.executePooled(sourceOf(configFor("postgresql", proxyPort)), 10, resolveLoopback, SqlDeadlineSeam.admit, registry, caps = limits, claim = claim)

    "leave the read its rows and stay out of the pool when the reset on return gets no answer" in behindProxy("postgresql") { (proxy, _) =>
      val limits   = caps(5.seconds, Step)
      val registry = pooledRegistry(limits)
      try {
        proxy.silenceOn("DISCARD ALL")
        val (rows, claim) = newClaim()
        val (result, _)   = bounded(5.seconds)(read(proxy.port, registry, claim, limits))
        result.map(_.size) shouldBe Right(1)
        registry.idleCount(sourceOf(configFor("postgresql", proxy.port)).id) shouldBe 0
        proxy.clientClosed(0, 1.second) shouldBe true
        rows.inUse shouldBe 0L
      } finally registry.closeAll()
    }

    "be replaced by a new one, within the limit for opening it, when it stopped answering while idle" in behindProxy("postgresql") { (proxy, _) =>
      val limits   = caps(5.seconds, 3.seconds)
      val registry = pooledRegistry(limits)
      try {
        bounded(10.seconds)(read(proxy.port, registry, newClaim()._2, limits))._1.map(_.size) shouldBe Right(1)
        proxy.silenceOpen()
        val (result, took) = bounded(6.seconds)(read(proxy.port, registry, newClaim()._2, limits))
        result.map(_.size) shouldBe Right(1)
        took should be < 5.seconds
        proxy.accepted shouldBe 2
        proxy.clientClosed(0, 1.second) shouldBe true
      } finally registry.closeAll()
    }

    "reset an idle connection for no longer than a slow lookup left of the limit for opening" in behindProxy("postgresql") { (proxy, _) =>
      // Half the step limit (3 s) is more than the 0.5 s the second read's lookup leaves of the limit for opening.
      val limits   = caps(2.seconds, 6.seconds)
      val registry = pooledRegistry(limits)
      try {
        bounded(10.seconds)(read(proxy.port, registry, newClaim()._2, limits))._1.map(_.size) shouldBe Right(1)
        proxy.silenceOpen()
        proxy.silenceNew()
        val slowLookup: SqlDeadlineSeam.Resolve = host => { Thread.sleep(1500); resolveLoopback(host) }
        val (result, took) = bounded(8.seconds)(SqlConnectorDriver.executePooled(sourceOf(configFor("postgresql", proxy.port)), 10, slowLookup,
          SqlDeadlineSeam.admit, registry, caps = limits, claim = newClaim()._2))
        result shouldBe Left(ReadFailed)
        took should be < 3.seconds
        proxy.clientClosed(0, 1.second) shouldBe true
      } finally registry.closeAll()
    }

    "fail at the one limit for opening when the new connection gets no answer either" in behindProxy("postgresql") { (proxy, _) =>
      val limits   = caps(2.seconds, 3.seconds)
      val registry = pooledRegistry(limits)
      try {
        bounded(10.seconds)(read(proxy.port, registry, newClaim()._2, limits))._1.map(_.size) shouldBe Right(1)
        proxy.silenceOpen()
        proxy.silenceNew()
        val (rows, claim)  = newClaim()
        val (result, took) = bounded(5.seconds)(read(proxy.port, registry, claim, limits))
        result shouldBe Left(ReadFailed)
        took should be < 3.seconds
        proxy.accepted shouldBe 2
        rows.inUse shouldBe 0L
      } finally registry.closeAll()
    }
  }
}
