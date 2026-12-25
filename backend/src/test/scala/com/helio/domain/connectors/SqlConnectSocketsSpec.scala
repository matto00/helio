package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.IOException
import java.net.{Socket, SocketException}
import java.util.concurrent.{CountDownLatch, TimeUnit}

/** HEL-2256: the holder of one connect's sockets, and the helper pool of the waits that are not on a socket. */
class SqlConnectSocketsSpec extends AnyWordSpec with Matchers {

  "ConnectSockets" should {

    "close a held socket when the connect expires" in {
      val sockets = new ConnectSockets
      val socket  = new Socket()
      sockets.hold(socket)
      socket.isClosed shouldBe false
      sockets.expire()
      socket.isClosed shouldBe true
    }

    "close and refuse a socket after expiry, with an IOException that is not a SocketException" in {
      val sockets = new ConnectSockets
      sockets.expire()
      val socket  = new Socket()
      val refusal = intercept[IOException](sockets.hold(socket))
      refusal should not be a[SocketException]
      socket.isClosed shouldBe true
    }

    "leave the socket of a connect that succeeded alone, then and at a late expiry" in {
      val sockets = new ConnectSockets
      val socket  = new Socket()
      sockets.closingOnFailure { sockets.hold(socket); "connected" }(_ => fail("discarded")) shouldBe "connected"
      sockets.expire()
      socket.isClosed shouldBe false
      val later = new Socket()
      sockets.hold(later)
      later.isClosed shouldBe false
      socket.close()
      later.close()
    }

    "discard a connection that arrives after expiry and fail" in {
      val sockets   = new ConnectSockets
      val socket    = new Socket()
      var discarded = List.empty[String]
      intercept[IOException] {
        sockets.closingOnFailure { sockets.hold(socket); sockets.expire(); "late" }(c => discarded ::= c)
      }
      discarded shouldBe List("late")
      socket.isClosed shouldBe true
    }

    "close the sockets of a connect that failed" in {
      val sockets = new ConnectSockets
      val socket  = new Socket()
      intercept[IllegalStateException] {
        sockets.closingOnFailure[String] { sockets.hold(socket); throw new IllegalStateException("x") }(_ => ())
      }
      socket.isClosed shouldBe true
    }

    "close every socket when hold and expire race" in {
      (1 to 300).foreach { _ =>
        val sockets = new ConnectSockets
        val socket  = new Socket()
        val go      = new CountDownLatch(1)
        val holder = new Thread(() => {
          go.await()
          try sockets.hold(socket)
          catch { case _: IOException => () }
        })
        val expirer = new Thread(() => { go.await(); sockets.expire() })
        holder.start()
        expirer.start()
        go.countDown()
        holder.join(2000)
        expirer.join(2000)
        socket.isClosed shouldBe true
      }
    }
  }

  "a helper pool" should {

    /** A pool of one thread, busy until the returned latch is counted down. */
    def busy(pool: SqlHelperPool): CountDownLatch = {
      val release = new CountDownLatch(1)
      val started = new CountDownLatch(1)
      val t       = new Thread(() => { pool.within(10000000000L) { started.countDown(); release.await(10, TimeUnit.SECONDS) }; () })
      t.setDaemon(true)
      t.start()
      started.await(2, TimeUnit.SECONDS) shouldBe true
      release
    }

    "remove a call whose time ran out while it waited for a thread, which then never starts" in {
      val pool    = new SqlHelperPool("spec-queued", 1)
      val release = busy(pool)
      @volatile var ran = false
      pool.within(100000000L) { ran = true } shouldBe None
      pool.queued shouldBe 0
      release.countDown()
      // A later call runs after anything still queued would have.
      pool.within(2000000000L)("next") shouldBe Some("next")
      ran shouldBe false
    }

    "start nothing when no time is left" in {
      val pool          = new SqlHelperPool("spec-late", 1)
      @volatile var ran = false
      pool.within(0L) { ran = true } shouldBe None
      Thread.sleep(100)
      ran shouldBe false
    }

    "pass on the body's own throwable, errors included" in {
      val pool  = new SqlHelperPool("spec-throw", 1)
      val error = new NoClassDefFoundError("x")
      intercept[NoClassDefFoundError](pool.within(2000000000L)(throw error)) should be theSameInstanceAs error
    }

    "run each call on a reused thread with that caller's context class loader, and put the thread's own back" in {
      val pool  = new SqlHelperPool("spec-loader", 1)
      val usual = Thread.currentThread.getContextClassLoader

      /** The pool thread and the loader it runs a call with, for a caller whose loader is `loader`. */
      def call(loader: ClassLoader): (Thread, ClassLoader) = {
        Thread.currentThread.setContextClassLoader(loader)
        try pool.within(2000000000L)(Thread.currentThread -> Thread.currentThread.getContextClassLoader).get
        finally Thread.currentThread.setContextClassLoader(usual)
      }

      // The first call makes the thread.
      val (worker, _) = call(usual)
      val threadOwn   = worker.getContextClassLoader
      Seq(new ClassLoader(usual) {}, new ClassLoader(usual) {}).foreach { caller =>
        val (thread, seen) = call(caller)
        thread should be theSameInstanceAs worker
        seen should be theSameInstanceAs caller
        // A further call on the single thread starts only after the previous one has put the thread's loader back.
        call(usual)
        worker.getContextClassLoader should be theSameInstanceAs threadOwn
      }
    }
  }
}
