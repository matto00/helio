package com.helio.domain.connectors

import com.helio.domain.model.SqlSourceConfig
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.AcceptRecordingListener
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.{File, IOException}
import com.mysql.cj.conf.DefaultPropertySet

import java.net.{InetAddress, InetSocketAddress, Socket, SocketException}
import java.nio.file.{Files, Paths}
import java.util.Properties
import scala.jdk.CollectionConverters._

class SqlEgressSocketFactoriesSpec extends AnyWordSpec with Matchers {

  private val blockedByPolicy: InetAddress => Boolean = ContentSourceSupport.isBlockedAddress

  "EgressValidatingSocket" should {

    "refuse a loopback address without connecting, and close itself" in {
      val listener = AcceptRecordingListener.start()
      try {
        val socket = new EgressValidatingSocket
        EgressConnectGuard.withPredicate(blockedByPolicy) {
          val ex = intercept[EgressConnectRefusedException](socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress, listener.port), 1000))
          ex.getCause shouldBe a[SqlEgressRefusedException]
        }
        socket.isClosed shouldBe true
        // HEL-1341 D4: sentinel-identified barrier -- nothing but the sentinel was ever accepted.
        val (accepted, sentinelPort) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinelPort)
      } finally listener.close()
    }

    "refuse a link-local metadata address" in {
      val socket = new EgressValidatingSocket
      EgressConnectGuard.withPredicate(blockedByPolicy) {
        intercept[EgressConnectRefusedException](socket.connect(new InetSocketAddress(InetAddress.getByName("169.254.169.254"), 80), 1000))
      }
    }

    "refuse an unresolved address (fail closed)" in {
      val socket = new EgressValidatingSocket
      EgressConnectGuard.withPredicate(_ => false) {
        intercept[EgressConnectRefusedException](socket.connect(InetSocketAddress.createUnresolved("localhost", 5432), 1000))
      }
      socket.isClosed shouldBe true
    }

    "connect when the address is allowed" in {
      val listener = AcceptRecordingListener.start()
      try {
        val socket = new EgressValidatingSocket
        EgressConnectGuard.withPredicate(_ => false)(socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress, listener.port), 1000))
        socket.isConnected shouldBe true
        socket.close()
        // HEL-1341 D3: bounded state wait (AcceptStateWaitDeadline) instead of a fixed sleep.
        listener.awaitAccepted(1) shouldBe true
        listener.acceptedPorts should have size 1
      } finally listener.close()
    }

    "use the production denylist when no predicate is set" in {
      val socket = new EgressValidatingSocket
      intercept[EgressConnectRefusedException](socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress, 5432), 1000))
    }

    "refuse with an IOException that is not a SocketException (mysql's address loop swallows SocketException)" in {
      val ex = new EgressConnectRefusedException("x")
      ex shouldBe an[IOException]
      ex should not be a[SocketException]
    }
  }

  "the driver factories" should {

    // HEL-2088 (d): the PG factory connects the socket itself to the pinned address (so pgjdbc never looks the host up) and refuses without a target.
    def pinnedTo(listener: AcceptRecordingListener, address: String, predicate: InetAddress => Boolean = _ => false) =
      ConnectTarget(Vector(InetAddress.getByName(address)), listener.port, predicate, "db.seam-d.invalid")

    "hand pgjdbc a socket ALREADY connected to the pinned address from createSocket()" in {
      val listener = AcceptRecordingListener.start(InetAddress.getByName("127.0.0.2"), 0)
      try {
        val socket = EgressConnectGuard.withTarget(pinnedTo(listener, "127.0.0.2"))(new PgEgressSocketFactory(new Properties()).createSocket())
        socket shouldBe an[EgressValidatingSocket]
        socket.isConnected shouldBe true
        socket.getInetAddress shouldBe InetAddress.getByName("127.0.0.2")
        socket.close()
        listener.awaitAccepted(1) shouldBe true
      } finally listener.close()
    }

    "refuse createSocket() when no target was captured (fail closed), even when the predicate admits everything" in {
      EgressConnectGuard.withPredicate(_ => false) {
        intercept[EgressConnectRefusedException](new PgEgressSocketFactory(new Properties()).createSocket())
      }
    }

    "refuse createSocket() when the pinned address is blocked by the predicate, opening no connection" in {
      val listener = AcceptRecordingListener.start()
      try {
        val target = pinnedTo(listener, "127.0.0.1", blockedByPolicy)
        EgressConnectGuard.withTarget(target)(intercept[EgressConnectRefusedException](new PgEgressSocketFactory(new Properties()).createSocket()))
        val (accepted, sentinel) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinel)
      } finally listener.close()
    }

    "refuse the overloads for an address outside the pinned set, a wrong port, or a host name" in {
      val listener = AcceptRecordingListener.start()
      try {
        val factory = EgressConnectGuard.withTarget(pinnedTo(listener, "127.0.0.1"))(new PgEgressSocketFactory(new Properties()))
        intercept[EgressConnectRefusedException](factory.createSocket(InetAddress.getByName("127.0.0.9"), listener.port))
        intercept[EgressConnectRefusedException](factory.createSocket(InetAddress.getByName("127.0.0.1"), listener.port + 1))
        intercept[EgressConnectRefusedException](factory.createSocket("localhost", listener.port))
        intercept[EgressConnectRefusedException](factory.createSocket("localhost", listener.port, InetAddress.getLoopbackAddress, 0))
        val (accepted, sentinel) = listener.acceptedThroughSentinel()
        accepted shouldBe List(sentinel)
        // the pinned address on the pinned port is the one overload that connects
        factory.createSocket(InetAddress.getByName("127.0.0.1"), listener.port).close()
        listener.awaitAccepted(2) shouldBe true
      } finally listener.close()
    }

    "have the MySQL factory refuse to connect with no target anywhere (fail closed)" in {
      val pset = new DefaultPropertySet()
      EgressConnectGuard.withPredicate(_ => false) {
        intercept[EgressConnectRefusedException](new MysqlEgressSocketFactory().connect[Socket]("db.seam-d.invalid", 3306, pset, 0))
      }
    }

    "have the MySQL factory refuse a port other than the pinned one" in {
      val target = ConnectTarget(Vector(InetAddress.getByName("127.0.0.1")), 3306, _ => false, "db.seam-d.invalid")
      EgressConnectGuard.withTarget(target) {
        intercept[EgressConnectRefusedException](new MysqlEgressSocketFactory().connect[Socket]("db.seam-d.invalid", 3307, new DefaultPropertySet(), 0))
      }
    }

    "be attached by connectionProperties for each supported dialect, via Properties and never the URL" in {
      def cfg(d: String) = SqlSourceConfig(d, "db.example.com", 5432, "app", "u", "p", "SELECT 1")
      val pg = SqlConnectorDriver.connectionProperties(cfg("postgresql"))
      pg.getProperty("socketFactory") shouldBe classOf[PgEgressSocketFactory].getName
      pg.getProperty("loginTimeout") shouldBe "0"
      SqlConnectorDriver.connectionProperties(cfg("mysql")).getProperty("socketFactory") shouldBe classOf[MysqlEgressSocketFactory].getName
      Seq("postgresql", "mysql").foreach(d => SqlConnectorDriver.buildJdbcUrl(cfg(d)) should not include "socketFactory")
    }
  }

  "the application's own database connections" should {
    "never reference the egress factories" in {
      val root = Seq("src/main/scala", "backend/src/main/scala").map(new File(_)).find(_.isDirectory).get.toPath
      val referencing = Files.walk(root).iterator().asScala
        .filter(p => p.toString.endsWith(".scala"))
        .filter { p =>
          val text = Files.readString(p)
          text.contains("PgEgressSocketFactory") || text.contains("MysqlEgressSocketFactory") || text.contains("EgressConnectGuard")
        }
        .map(_.getFileName.toString)
        .toSet
      referencing shouldBe Set("SqlEgressSocketFactories.scala", "SqlConnectorDriver.scala")
    }

    "keep PipelineRunNotifyBus on a plain DriverManager connection" in {
      val bus = Files.readString(Paths.get(Seq("src/main/scala", "backend/src/main/scala").map(new File(_)).find(_.isDirectory).get.getPath,
        "com/helio/api/routes/pipelines/PipelineRunNotifyBus.scala"))
      bus should include("DriverManager.getConnection(dbUrl, dbUser, dbPassword)")
      bus should not include "socketFactory"
    }
  }
}
