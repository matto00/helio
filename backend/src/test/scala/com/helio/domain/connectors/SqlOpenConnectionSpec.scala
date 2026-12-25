package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.IOException
import java.lang.reflect.Method
import java.net.Socket
import java.sql.{Connection, PreparedStatement, Statement}
import java.util.concurrent.{CopyOnWriteArrayList, CountDownLatch, TimeUnit}
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.jdk.CollectionConverters._
import scala.util.control.ControlThrowable

/** HEL-2264: the pieces of the limits on an open connection, over fake driver connections. */
class SqlOpenConnectionSpec extends AnyWordSpec with Matchers with SqlDeadlineSpecSupport {

  private val Step = 200.millis

  /** `delegate`, with `on` run before the calls it names, every call recorded in `calls`. */
  private class Recorded(on: PartialFunction[String, Unit] = PartialFunction.empty) {
    val calls   = new CopyOnWriteArrayList[String]()
    val session = new FakePgJdbc.Server().seed()

    val conn: Connection = FakePgJdbc.proxyOf(classOf[Connection]) { (m, a) =>
      calls.add(m.getName)
      on.lift(m.getName)
      m.getName match {
        case "prepareStatement" => recorded(classOf[PreparedStatement], call(m, a))
        case _                  => call(m, a)
      }
    }

    private def call(m: Method, a: Array[AnyRef]): AnyRef = m.invoke(session.conn, a: _*)

    private def recorded[T <: Statement](cls: Class[T], real: AnyRef): AnyRef =
      FakePgJdbc.proxyOf(cls) { (m, a) => calls.add(m.getName); m.invoke(real, a: _*) }

    def aborted: Boolean = calls.contains("abort")
  }

  /** `conn` as [[SqlConnectorDriver.connect]] would hand it out, with short limits. */
  private def opened(conn: Connection, step: FiniteDuration = Step): Connection =
    SqlConnectorDriver.connect(config("postgresql", 5999), resolveLoopback, SqlDeadlineSeam.admit,
      caps = SqlDeadlineSeam.caps(5.seconds).copy(stepLimit = step), getConnection = (_, _) => conn)

  private def eventually(check: => Boolean): Boolean = {
    val end = System.nanoTime() + 2.seconds.toNanos
    while (!check && System.nanoTime() < end) Thread.sleep(10)
    check
  }

  private def pastTheLimit(): Unit = Thread.sleep((Step * 2).toMillis)

  "a step" should {

    "never kill a connection once it has finished" in {
      val r    = new Recorded()
      val conn = opened(r.conn)
      SqlOpenConnection.step(conn)(1) shouldBe 1
      pastTheLimit()
      r.aborted shouldBe false
    }

    "agree with its own outcome when it ends at about the limit" in {
      val runs = (1 to 60).map { i =>
        val r = new Recorded()
        SqlOpenConnection.register(r.conn, new ConnectSockets(5.millis))
        val expired =
          try { SqlOpenConnection.step(r.conn)(Thread.sleep(3L + i % 5)); false }
          catch { case _: SqlStepLimitException => true }
        r -> expired
      }
      runs.map(_._2).distinct should have size 2
      Thread.sleep(200)
      runs.foreach { case (r, expired) => r.aborted shouldBe expired }
    }

    "report the limit, and kill the connection, whatever an expired body returned or threw" in {
      Seq[() => Unit](() => (), () => throw new IllegalStateException("driver")).foreach { end =>
        val r    = new Recorded()
        val conn = opened(r.conn)
        intercept[SqlStepLimitException](SqlOpenConnection.step(conn) { pastTheLimit(); end() }).limit shouldBe Step
        eventually(r.aborted) shouldBe true
      }
    }

    "let a failure of a body that ended in time, and control throwables, through" in {
      val conn = opened(new Recorded().conn)
      intercept[IllegalStateException](SqlOpenConnection.step(conn)(throw new IllegalStateException("x")))
      intercept[StackOverflowError](SqlOpenConnection.step(conn) { pastTheLimit(); throw new StackOverflowError() })
      intercept[ControlThrowable](SqlOpenConnection.step(conn) { pastTheLimit(); throw new ControlThrowable {} })
    }

    "use the shorter of the connection's limit and the caller's" in {
      val conn = opened(new Recorded().conn, 5.seconds)
      intercept[SqlStepLimitException](SqlOpenConnection.step(conn, Some(Step))(pastTheLimit())).limit shouldBe Step
    }

    "abort a connection no connect registered, at the default limit" in {
      val r = new Recorded()
      SqlOpenConnection.limit(r.conn) shouldBe SqlOpenConnection.DefaultLimit
      SqlOpenConnection.kill(r.conn)
      r.aborted shouldBe true
    }

    "keep the thread and the rows claim until a driver call that returns late has returned" in {
      val release = new CountDownLatch(1)
      val r       = new Recorded({ case "setAutoCommit" => release.await(5, TimeUnit.SECONDS); () })
      val (rows, claim) = newClaim()
      val running = SqlConnectorDriver.readOn(config("postgresql", 5999), 10, SqlReadCaps.default, null, claim)(() => opened(r.conn))
      try {
        eventually(r.aborted) shouldBe true
        Thread.sleep(300)
        running.isCompleted shouldBe false
        rows.inUse should be > 0L
      } finally release.countDown()
      Await.result(running, 5.seconds).left.map(_.getClass) shouldBe Left(classOf[SqlStepLimitException])
      rows.inUse shouldBe 0L
    }
  }

  "a pool sweep over a connection whose close blocks until it is aborted" should {
    "end" in {
      val aborted = new CountDownLatch(1)
      val r = new Recorded({
        case "close" => aborted.await(20, TimeUnit.SECONDS); ()
        case "abort" => aborted.countDown()
      })
      var now  = 0L
      val pool = new SqlConnectionPool("f", SqlPoolBounds(), () => now)
      pool.giveBack(PooledConnection(opened(r.conn), 0L)) shouldBe true
      now = 1.hour.toMillis
      bounded(3.seconds)(Future(pool.sweep()))
      r.aborted shouldBe true
    }
  }

  "the connection test's probe" should {
    "set no query timeout, which would open a cancel connection past the total" in {
      val r = new Recorded()
      SqlConnectionProbe.test("SELECT 1", "postgresql", () => r.conn) shouldBe Right(())
      r.calls.asScala should contain("executeQuery")
      r.calls.asScala should not contain "setQueryTimeout"
    }
  }

  "a connection whose step ran out of time" should {
    "never be kept by a pool" in {
      SqlPooledAccess.poisonsConnection(new SqlStepLimitException(Step)) shouldBe true
      SqlPooledAccess.poisonsConnection(new RuntimeException(new SqlStepLimitException(Step))) shouldBe true
    }
  }

  "the holder of a connect's sockets" should {

    def succeeded(holder: ConnectSockets): ConnectSockets = { holder.closingOnFailure(())(_ => ()); holder }

    "leave them open past the connect's own deadline, and close them for endOpen" in {
      val holder = new ConnectSockets(Step)
      val socket = new Socket()
      holder.hold(socket)
      succeeded(holder).expire()
      socket.isClosed shouldBe false
      holder.endOpen()
      socket.isClosed shouldBe true
    }

    "give a cancel connection a holder of its own, which expires at the step limit" in {
      val holder = succeeded(new ConnectSockets(Step))
      val cancel = holder.opening()
      cancel should not be theSameInstanceAs(holder)
      val socket = new Socket()
      cancel.hold(socket)
      holder.cancelDeadline.map(_.limit) shouldBe Some(Step)
      eventually(socket.isClosed) shouldBe true
      intercept[IOException](cancel.hold(new Socket()))
    }

    "be that holder while the connect is running, after it failed and after it expired" in {
      val running = new ConnectSockets(Step)
      running.opening() should be theSameInstanceAs running
      val failed = new ConnectSockets(Step)
      intercept[IOException](failed.closingOnFailure[Unit](throw new IOException("x"))(_ => ()))
      failed.opening() should be theSameInstanceAs failed
      val expired = new ConnectSockets(Step)
      expired.expire()
      intercept[IOException](succeeded(expired))
      expired.opening() should be theSameInstanceAs expired
      intercept[IOException](expired.opening().hold(new Socket()))
    }
  }
}
