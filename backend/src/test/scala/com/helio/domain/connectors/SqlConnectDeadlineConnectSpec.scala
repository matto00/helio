package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSource, SqlTlsMode, UserId}
import com.helio.testsupport.{SqlBlackHole, SqlStallServer}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{InetAddress, ServerSocket}
import java.sql.{Connection, SQLException}
import java.time.Instant
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.util.Properties
import javax.net.ssl.SSLException
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.jdk.CollectionConverters._
import scala.util.Success

/** HEL-2256: what `connect` does with the deadline around the driver call, and which limit each entry point runs under. */
class SqlConnectDeadlineConnectSpec extends AnyWordSpec with Matchers with SqlDeadlineSpecSupport {

  private val Limit = 300.millis

  private def open(mode: SqlTlsMode, limit: FiniteDuration)(driver: => Connection): Connection =
    SqlConnectorDriver.connect(
      config("postgresql", 5999, mode),
      resolveLoopback,
      SqlDeadlineSeam.admit,
      caps = SqlDeadlineSeam.caps(limit),
      getConnection = (_: String, _: Properties) => driver
    )

  private def pastTheDeadline(): Unit = Thread.sleep((Limit + 200.millis).toMillis)

  "a connect whose driver returns after the deadline" should {

    "close the connection that arrived and fail with the deadline" in {
      val session = new FakePgJdbc.Server().seed()
      intercept[SqlConnectDeadlineException](open(SqlTlsMode.Insecure, Limit) { pastTheDeadline(); session.conn })
      session.closed shouldBe true
    }

    "report the deadline, not TLS verification, when the failure looks like a TLS one" in {
      intercept[SqlConnectDeadlineException] {
        open(SqlTlsMode.Verify, Limit) { pastTheDeadline(); throw new SQLException("x", new SSLException("closed")) }
      }
    }

    "still report a TLS failure that happened inside the limit as one" in {
      intercept[SqlTlsRefusedException](open(SqlTlsMode.Verify, 5.seconds)(throw new SQLException("x", new SSLException("bad certificate"))))
    }

    "hold the rows claim until the attempt has ended" in {
      val (rows, claim) = newClaim()
      val release       = new CountDownLatch(1)
      val running = SqlConnectorDriver.readOn(config("postgresql", 5999), 10, SqlDeadlineSeam.caps(Limit), null, claim)(() =>
        open(SqlTlsMode.Insecure, Limit) { release.await(10, TimeUnit.SECONDS); throw new SQLException("ended") }
      )
      try {
        Thread.sleep((Limit + 500.millis).toMillis)
        running.isCompleted shouldBe false
        rows.inUse should be > 0L
      } finally release.countDown()
      Await.result(running, 5.seconds).left.map(SqlFailureMessage(_)) shouldBe Left(ReadFailed)
      rows.inUse shouldBe 0L
    }

    "leave no deadline on the thread after the connect" in {
      var inside: Option[FiniteDuration] = None
      val session                        = new FakePgJdbc.Server().seed()
      open(SqlTlsMode.Insecure, 5.seconds) { inside = SqlConnectDeadline.current.map(_.limit); session.conn }
      inside shouldBe Some(5.seconds)
      SqlConnectDeadline.current shouldBe None
    }
  }

  "a pooled borrow" should {
    "run the query body with no deadline on the thread, and open under the borrow's own" in {
      val fake                           = new FakePgJdbc.Server()
      var opening: Option[FiniteDuration] = None
      val registry = new SqlPoolRegistry(opener = (c, r, b) => { opening = SqlConnectDeadline.current.map(_.limit); fake.opener(c, r, b) })
      val source = SqlSource(DataSourceId("s-body"), "n", UserId("u-body"), Instant.now(), Instant.now(), config("postgresql", 5999))
      try {
        val body = SqlPooledAccess.withConnection(source, resolveLoopback, SqlDeadlineSeam.admit, registry, 7.seconds)(_ => SqlConnectDeadline.current)
        body shouldBe None
        opening shouldBe Some(7.seconds)
        SqlConnectDeadline.current shouldBe None
      } finally registry.closeAll()
    }
  }

  "each entry point" should {

    "open its connection under its own limit: 30 s for the engine's reads, 15 s for the rest" in {
      val server = new ServerSocket(0, 50, loopback)
      val hangUp = new Thread(() =>
        try while (true) server.accept().close()
        catch { case _: Exception => () })
      hangUp.setDaemon(true)
      hangUp.start()

      def limitsDuring(dialect: String)(call: (String => Boolean) => Any): Set[FiniteDuration] = {
        val seen = new ConcurrentLinkedQueue[FiniteDuration]()
        call { _ => SqlConnectDeadline.current.foreach(d => seen.add(d.limit)); false }
        seen.asScala.toSet
      }

      try {
        Seq("postgresql", "mysql").foreach { dialect =>
          val cfg = config(dialect, server.getLocalPort)
          def recording(seen: String => Boolean): (String, InetAddress) => Boolean = (host, _) => seen(host)
          val (_, claim) = newClaim()
          val ctx        = ConnectorResolveContext.Internal
          val pooled     = SqlSource(DataSourceId(s"s-$dialect"), "n", UserId("u-limits"), Instant.now(), Instant.now(), cfg)
          val registry   = new SqlPoolRegistry(opener = (c, r, b) => SqlConnectorDriver.connect(c, r, b))
          def limits(run: ((String, InetAddress) => Boolean) => Any): Set[FiniteDuration] =
            limitsDuring(dialect)(seen => run(recording(seen)))
          def done[T](f: Future[T]): T = Await.result(f, 10.seconds)

          try {
            limits(b => done(SqlConnectorDriver.fetch(cfg, 5, ctx, resolveLoopback, b))) shouldBe Set(30.seconds)
            limits(b => done(SqlConnectorDriver.fetchPooled(pooled, 5, resolveLoopback, b, registry))) shouldBe Set(30.seconds)
            limits(b => done(SqlConnectorDriver.execute(cfg, 5, resolveLoopback, b, claim = claim))) shouldBe Set(15.seconds)
            limits(b => done(SqlConnectorDriver.executePooled(pooled, 5, resolveLoopback, b, registry))) shouldBe Set(15.seconds)
            limits(b => done(SqlConnectorDriver.inferSchema(cfg, ctx, resolveLoopback, b))) shouldBe Set(15.seconds)
            limits(b => done(SqlConnectorDriver.inferSchemaPooled(pooled, resolveLoopback, b, registry))) shouldBe Set(15.seconds)
            limits(b => done(SqlConnectorDriver.testConnection(cfg, ctx, resolveLoopback, b))) shouldBe Set(15.seconds)
          } finally registry.closeAll()
        }
      } finally server.close()
    }
  }

  "a mysql source with several validated addresses" should {

    val second = InetAddress.getByName("127.0.0.2")
    val both: SqlDeadlineSeam.Resolve = _ => Success(Array(loopback, second))

    "end at the one deadline when each accepts and stays silent" in {
      val one = new SqlStallServer("mysql", SqlStallServer.Silent)
      val two = new SqlStallServer("mysql", SqlStallServer.Silent, second, one.port)
      try {
        val (rows, claim)  = newClaim()
        val (result, took) = bounded(3.seconds)(SqlDeadlineSeam.read(config("mysql", one.port), 1.second, both, claim))
        result shouldBe Left(ReadFailed)
        took should be < 2.seconds
        rows.inUse shouldBe 0L
        two.accepted shouldBe 0
      } finally { one.close(); two.close() }
    }

    "not try the next address once the deadline has closed a connect that never completed" in {
      val hole = new SqlBlackHole()
      val two  = new SqlStallServer("mysql", SqlStallServer.Silent, second, hole.port)
      try {
        val (_, claim)     = newClaim()
        val (result, took) = bounded(3.seconds)(SqlDeadlineSeam.read(config("mysql", hole.port), 1.second, both, claim))
        result shouldBe Left(ReadFailed)
        took should be < 2.seconds
        Thread.sleep(150)
        two.accepted shouldBe 0
      } finally { hole.close(); two.close() }
    }
  }
}
