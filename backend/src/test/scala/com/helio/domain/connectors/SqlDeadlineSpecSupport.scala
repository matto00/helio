package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{SqlSourceConfig, SqlTlsMode}
import org.scalatest.matchers.should.Matchers
import org.scalatest.{BeforeAndAfterAll, Suite}

import java.net.InetAddress
import java.util.concurrent.{Executors, ThreadFactory, TimeoutException}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Success

/** HEL-2256: shared fixtures of the deadline specs. Every server is on a loopback port the test opened itself. */
trait SqlDeadlineSpecSupport extends BeforeAndAfterAll { self: Suite with Matchers =>

  private val threads = Executors.newCachedThreadPool(new ThreadFactory {
    override def newThread(r: Runnable): Thread = { val t = new Thread(r, "sql-deadline-spec"); t.setDaemon(true); t }
  })
  protected implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(threads)

  override def afterAll(): Unit = { threads.shutdownNow(); super.afterAll() }

  protected val loopback: InetAddress                = InetAddress.getByName("127.0.0.1")
  protected val resolveLoopback: SqlDeadlineSeam.Resolve = _ => Success(Array(loopback))
  protected val Host                                 = "db.deadline.invalid"

  protected val ReadFailed       = "SQL execution failed"
  protected val ConnectionFailed = "SQL connection failed"

  protected def config(dialect: String, port: Int, mode: SqlTlsMode = SqlTlsMode.Insecure, password: String = "pw"): SqlSourceConfig =
    SqlSourceConfig(dialect, Host, port, "db", "user", password, "SELECT 1", tlsMode = mode)

  protected def newClaim(): (WeightedReadPool, SqlRowsClaim) = {
    val rows = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
    rows -> SqlRowsClaim(rows, () => ClaimBudget.requestDeadline(1.second))
  }

  /** The result of `f` and the time it took; a failure naming the wait when it has not ended after `within`. */
  protected def bounded[T](within: FiniteDuration)(f: => Future[T]): (T, FiniteDuration) = {
    val started = System.nanoTime()
    val running = f
    val result =
      try Await.result(running, within)
      catch { case _: TimeoutException => fail(s"still running after $within") }
    result -> (System.nanoTime() - started).nanos
  }
}
