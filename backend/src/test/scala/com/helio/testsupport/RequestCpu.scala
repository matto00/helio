package com.helio.testsupport

import org.scalatest.Assertions.fail
import spray.json._

import java.lang.management.ManagementFactory
import scala.collection.immutable.HashMap
import scala.util.{Failure, Success, Try}
import scala.util.control.NonFatal

/** HEL-2221 / HEL-2248: CPU time of the WHOLE process around one request, less the JVM's collector and compiler threads (HEL-2326). A route spec's request is decoded and
 *  run on pool threads, not on the calling thread, so [[CpuTime]]'s per-thread figure would miss it. The specs run one request at a time; a warm-up request first keeps
 *  JIT and class loading out of the figure.
 *
 *  The bar is relative, never a number of milliseconds: a request over names that share one hash code must cost less than building ONE hashed map of those same names,
 *  measured in the same test, back to back, with the same meter, so a slower or busier machine slows both sides alike. */
object RequestCpu {
  private val bean = ManagementFactory.getOperatingSystemMXBean.asInstanceOf[com.sun.management.OperatingSystemMXBean]

  /** The 16,000 names the probes send, all with one hash code. */
  val Probe: Int = 16000

  /** A request must cost at most this share of one hashed map of its names. Below one on purpose: code that still builds even one such map (the stray `Set ++ Set`
   *  class of HEL-2221) costs at least a whole baseline more than the refusal and fails on every probe. */
  val Fraction: Double = 0.8

  /** The result of the last baseline, read here so building the map cannot be optimised away. */
  @volatile private var consumed: Int = 0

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

  /** Asserts that the smallest request CPU is at most `fraction` of the CPU of building one immutable `HashMap` of `names`.
   *
   *  Fast path: build the map once, run `request` three times; if the smallest is within HALF of `fraction`, that is enough (a single baseline can read high, and
   *  the halved allowance covers that). Otherwise: three back-to-back pairs of (build the map, run `request`), smallest against smallest, at the full `fraction`.
   *  Every figure is printed as `MEASURED`, the ratio last, even when the request's own assertion throws (that run's figure still counts, and the
   *  assertion error is rethrown after the ratio is printed, so a red run carries its ratio). `request` must be idempotent (a refusal, a GET). */
  def belowHashedMap(label: String, names: Seq[String], fraction: Double = Fraction)(request: => Any): Unit =
    if (!wellBelow(label, names, fraction, twin = None)(request)) pairsBelowHashedMap(label, names, fraction)(request)

  /** True when the request (less the twin, if there is one) is within half of `fraction` of one baseline, smallest of three runs each. A throwing
   *  `request` or `twin` ends it at once with that error, after the figures so far have been printed. */
  private def wellBelow(label: String, names: Seq[String], fraction: Double, twin: Option[() => Any])(request: => Any): Boolean = {
    val (base, _) = cpuOf(s"$label, hashed map of the names (fast path)") { consumed = HashMap.from(names.iterator.map(_ -> 1)).size }
    def smallest(what: String)(work: => Any): Double = (1 to 3).map { run =>
      val (ms, outcome) = cpuOf(s"$label$what (fast path $run)")(work)
      outcome.failed.foreach(throw _)
      ms
    }.min
    val twinMin = twin.map(t => smallest(", ordinary-names twin")(t()))
    val req     = smallest("")(request)
    val ratio   = (req - twinMin.getOrElse(0.0)) / math.max(base, 1.0)
    val less    = twinMin.fold("")(t => f" - ordinary twin $t%.0f ms")
    println(f"MEASURED $label: fast path ratio $ratio%.2f (request $req%.0f ms$less, hashed map $base%.0f ms, fast allowance ${fraction / 2}%.2f)")
    ratio <= fraction / 2
  }

  private def pairsBelowHashedMap(label: String, names: Seq[String], fraction: Double)(request: => Any): Unit = {
    val baselines                = Vector.newBuilder[Double]
    val requests                 = Vector.newBuilder[Double]
    var failure: Option[Throwable] = None
    var run                      = 1
    while (run <= 3 && failure.isEmpty) {
      baselines += cpuOf(s"$label, hashed map of the names (run $run)") { consumed = HashMap.from(names.iterator.map(_ -> 1)).size }._1
      val (ms, outcome) = cpuOf(s"$label (run $run)")(request)
      requests += ms
      failure = outcome.failed.toOption
      run += 1
    }
    val (base, req) = (baselines.result().min, requests.result().min)
    val ratio       = req / math.max(base, 1.0)
    println(f"MEASURED $label: ratio $ratio%.2f (request $req%.0f ms, hashed map $base%.0f ms, allowance $fraction%.2f)")
    failure.foreach(throw _)
    if (req > fraction * base) fail(f"$label: the request cost $req%.0f ms of CPU, ratio $ratio%.2f of one hashed map of its names ($base%.0f ms); allowed $fraction%.2f")
  }

  /** HEL-2234: for a WHOLE-RUN probe (a pipeline run: CSV read, engine, snapshot write), whose fixed cost is not the quadratic part under test. `twin` is the same work over
   *  ordinary names of the same size; asserts that the smallest `request` CPU minus the smallest `twin` CPU (the EXCESS the same-hash names add) is at most `fraction` of one
   *  hashed map of `names`. Subtracting the twin removes the fixed cost, which a slower CI runner inflates on both sides alike, so the allowance measures only what the crowded
   *  names add, not the run's own work. Fast path and fallback as in [[belowHashedMap]]: one baseline, three twins and three requests at half of `fraction`, else three
   *  back-to-back triples at the full `fraction`. Every figure is printed as `MEASURED`, the excess ratio last, even when `request`'s own assertion throws. `twin` and
   *  `request` must be repeatable (a run of a stored pipeline is). */
  def excessBelowHashedMap(label: String, names: Seq[String], fraction: Double = Fraction)(twin: => Any)(request: => Any): Unit =
    if (!wellBelow(label, names, fraction, twin = Some(() => twin))(request)) triplesExcessBelowHashedMap(label, names, fraction)(twin)(request)

  private def triplesExcessBelowHashedMap(label: String, names: Seq[String], fraction: Double)(twin: => Any)(request: => Any): Unit = {
    val baselines                  = Vector.newBuilder[Double]
    val twins                      = Vector.newBuilder[Double]
    val requests                   = Vector.newBuilder[Double]
    var failure: Option[Throwable] = None
    var run                        = 1
    while (run <= 3 && failure.isEmpty) {
      baselines += cpuOf(s"$label, hashed map of the names (run $run)") { consumed = HashMap.from(names.iterator.map(_ -> 1)).size }._1
      val (twinMs, twinOutcome) = cpuOf(s"$label, ordinary-names twin (run $run)")(twin)
      twins += twinMs
      val (ms, outcome) = cpuOf(s"$label (run $run)")(request)
      requests += ms
      failure = twinOutcome.failed.toOption.orElse(outcome.failed.toOption)
      run += 1
    }
    val (base, twinMin, req) = (baselines.result().min, twins.result().min, requests.result().min)
    val excess               = req - twinMin
    val ratio                = excess / math.max(base, 1.0)
    println(f"MEASURED $label: excess ratio $ratio%.2f (request $req%.0f ms - ordinary twin $twinMin%.0f ms = $excess%.0f ms, hashed map $base%.0f ms, allowance $fraction%.2f)")
    failure.foreach(throw _)
    if (excess > fraction * base) fail(f"$label: the request cost $excess%.0f ms of CPU more than its ordinary twin, ratio $ratio%.2f of one hashed map of its names ($base%.0f ms); allowed $fraction%.2f")
  }

  /** CPU of `work`, in ms: the process CPU less that of the JVM's collector and compiler threads, with the outcome; the figures are printed whether `work` returns or throws.
   *
   *  HEL-2326: late in a long test process an allocating request pays the collector's threads several times its own CPU (measured: 1040 ms of process CPU for a run of
   *  215 ms), while the hashed map it is compared with does not, so those threads are taken out. The figure is a subtraction from the process and not a sum over
   *  `ThreadMXBean`'s live threads on purpose: an application thread that ends inside the window stays in the process figure, where a sum would lose its work unseen.
   *  A collector or compiler thread that starts or ends inside the window, and any such thread where `/proc` cannot be read, is not subtracted: the figure reads high. */
  private def cpuOf[A](label: String)(work: => A): (Double, Try[A]) = {
    val before      = bean.getProcessCpuTime
    // Both readings of the JVM's threads lie INSIDE the process window, so what is subtracted was also counted.
    val jvmBefore   = JvmThreadCpu.read()
    val outcome     = try Success(work) catch { case NonFatal(e) => Failure(e) }
    val jvm         = JvmThreadCpu.since(jvmBefore) / 1e6
    val process     = (bean.getProcessCpuTime - before) / 1e6
    val ms          = math.max(process - jvm, 0.0)
    println(f"MEASURED $label: $ms%.0f ms CPU (process $process%.0f ms, collector and compiler threads $jvm%.0f ms)")
    (ms, outcome)
  }
}
