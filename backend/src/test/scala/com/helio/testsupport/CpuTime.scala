package com.helio.testsupport

import org.scalatest.matchers.should.Matchers

import java.lang.management.ManagementFactory

/** HEL-2212: CPU time of the calling thread (not wall clock), and the one comparison the work specs make: names picked to be slow take about as long as the same
 *  number of ordinary names. On unfixed code the chosen names are 5 to 100 times slower, so the allowance (a few times the ordinary time plus a floor that
 *  covers JIT and timer noise) is far from both sides. */
object CpuTime extends Matchers {
  private val bean = ManagementFactory.getThreadMXBean

  def millis[A](work: => A): (A, Double) = {
    val before = bean.getCurrentThreadCpuTime
    val result = work
    (result, (bean.getCurrentThreadCpuTime - before) / 1e6)
  }

  /** Runs `ordinary` twice (the second counts, the first warms the code up), then `chosen` once, and asserts the chosen names cost at most `factor` times the
   *  ordinary ones plus `floorMs`. */
  def aboutAsFastAs(label: String, factor: Double = 4.0, floorMs: Double = 100.0)(ordinary: => Any)(chosen: => Any): Unit = {
    ordinary
    val (_, plainMs)  = millis(ordinary)
    val (_, chosenMs) = millis(chosen)
    withClue(f"$label: chosen names took $chosenMs%.0f ms of CPU, ordinary names $plainMs%.0f ms (allowed ${factor * plainMs + floorMs}%.0f ms): ") {
      chosenMs should be <= (factor * plainMs + floorMs)
    }
  }
}
