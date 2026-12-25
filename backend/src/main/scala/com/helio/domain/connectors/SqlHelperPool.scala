package com.helio.domain.connectors

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{ExecutionException, FutureTask, LinkedBlockingQueue, ThreadFactory, ThreadPoolExecutor, TimeUnit, TimeoutException}

/** A bounded pool of daemon threads, which exit when idle, for a wait of a connect that is not on its socket (HEL-2256). */
private[connectors] final class SqlHelperPool(name: String, size: Int) {

  private val ids = new AtomicInteger(0)

  private val factory: ThreadFactory = task => {
    val t = new Thread(task, s"$name-${ids.incrementAndGet()}")
    t.setDaemon(true)
    t
  }

  // Core = maximum: with an unbounded queue a pool only grows to its core size.
  private val executor = {
    val e = new ThreadPoolExecutor(size, size, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue[Runnable](), factory)
    e.allowCoreThreadTimeOut(true)
    e
  }

  /** Calls still waiting for a free thread. */
  def queued: Int = executor.getQueue.size

  /** Runs `body` on a thread of this pool, with the caller's context class loader, and waits at most `nanos` for a free thread and the
   *  result together. `body`'s own result or throwable is passed on as it is. `None` when the time ran out: a call still waiting for a
   *  thread is removed and never starts, a running one ends by itself and its outcome is dropped. */
  def within[T](nanos: Long)(body: => T): Option[T] =
    if (nanos <= 0) None
    else {
      val loader = Thread.currentThread.getContextClassLoader
      val task = new FutureTask[T](() => {
        val thread   = Thread.currentThread
        val previous = thread.getContextClassLoader
        thread.setContextClassLoader(loader)
        try body
        finally thread.setContextClassLoader(previous)
      })
      executor.execute(task)
      try Some(task.get(nanos, TimeUnit.NANOSECONDS))
      catch {
        case _: TimeoutException   => None
        case e: ExecutionException => throw e.getCause
      } finally
        if (!task.isDone) {
          task.cancel(false)
          executor.remove(task)
          ()
        }
    }
}

/** The pools of the three waits, separate so that none can hold up another. A spec hands [[SqlConnectDeadline]] small ones. */
private[connectors] final case class SqlHelperPools(lookup: SqlHelperPool, ldap: SqlHelperPool, kerberos: SqlHelperPool)

private[connectors] object SqlHelperPools {
  lazy val default: SqlHelperPools = SqlHelperPools(
    new SqlHelperPool("sql-lookup", 64),
    new SqlHelperPool("sql-login-ldap", 16),
    new SqlHelperPool("sql-login-kerberos", 64)
  )
}
