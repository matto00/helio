package com.helio.testsupport

import spray.json._

import java.lang.management.ManagementFactory

/** HEL-2221: CPU time of the WHOLE process around one request (a route spec's request is decoded and run on pool threads, not on the calling thread, so
 *  [[CpuTime]]'s per-thread figure would miss it). The specs run one request at a time; a warm-up request first keeps JIT and class loading out of the figure.
 *  Every figure is printed as `MEASURED <label>: <n> ms CPU` so a saved runner output carries it. */
object RequestCpu {
  private val bean = ManagementFactory.getOperatingSystemMXBean.asInstanceOf[com.sun.management.OperatingSystemMXBean]

  /** The most CPU one request over 16,000 refused or non-degrading names may take. The fixed code measured 40 to 310 ms (a 2 MB body parse is most of the larger ones);
   *  the unfixed code spends 1.7 to 4.6 s and every mutation 0.9 s or more, so 600 ms keeps them all red and leaves headroom for a slower machine. */
  val BudgetMs: Double = 600.0

  /** The 16,000 names the probes send, all with one hash code. */
  val Probe: Int = 16000

  /** A JSON object of `entries`, built as text and parsed (spray parses into a `TreeMap`). `JsObject(VectorMap(...))` would put 16,000 same-hash keys in a
   *  hashed index of its own and spend the very CPU the probes measure on the client side. */
  def jsonObject(entries: Iterable[(String, JsValue)]): JsObject = {
    val text = new StringBuilder("{")
    var first = true
    entries.foreach { case (k, v) =>
      if (!first) text.append(',')
      first = false
      text.append(JsString(k).compactPrint).append(':').append(v.compactPrint)
    }
    JsonParser(text.append('}').toString).asJsObject
  }

  /** The smallest of three runs of an idempotent request (a refusal, a GET). Process CPU also counts JIT and background threads (an earlier test's follow-up work), which
   *  a repeat drops; a quadratic hashed map costs the same every run, so the minimum still shows it. Every run is printed. */
  def best[A](label: String)(work: => A): (A, Double) = {
    val runs = (1 to 3).map(i => millis(s"$label (run $i)")(work))
    (runs.last._1, runs.map(_._2).min)
  }

  def millis[A](label: String)(work: => A): (A, Double) = {
    val before = bean.getProcessCpuTime
    var ms = 0.0
    // Printed even when `work` throws (an unfixed run's refusal assertion fails after the request has already cost its CPU).
    try {
      val result = work
      ms = (bean.getProcessCpuTime - before) / 1e6
      (result, ms)
    } finally {
      println(f"MEASURED $label: ${(bean.getProcessCpuTime - before) / 1e6}%.0f ms CPU")
    }
  }
}
