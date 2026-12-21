package com.helio.testsupport

import com.sun.management.ThreadMXBean

import java.lang.management.ManagementFactory

/** Bytes allocated by a block of work, read from the JVM's per-thread allocation counters. `onThisThread` is exact for synchronous work;
 *  `onAllThreads` also counts work that hops to other threads (it can only miss a thread that ended during the block). */
object AllocationProbe {
  private val bean = ManagementFactory.getThreadMXBean.asInstanceOf[ThreadMXBean]

  def onThisThread[A](work: => A): (A, Long) = {
    val id     = Thread.currentThread().getId
    val before = bean.getThreadAllocatedBytes(id)
    val result = work
    (result, bean.getThreadAllocatedBytes(id) - before)
  }

  def onAllThreads[A](work: => A): (A, Long) = {
    val before = total()
    val result = work
    (result, total() - before)
  }

  private def total(): Long = {
    val ids = bean.getAllThreadIds
    bean.getThreadAllocatedBytes(ids).filter(_ > 0L).sum
  }
}
