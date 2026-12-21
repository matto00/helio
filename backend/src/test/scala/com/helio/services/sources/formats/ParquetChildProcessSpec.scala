package com.helio.services.sources.formats

import com.helio.services.sources.formats.ParquetChildProcess._
import com.helio.testkit.TempDirectorySupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import java.util.concurrent.{ConcurrentHashMap, TimeUnit}
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** What a launcher call returned or threw on its own thread, and whether that thread's interrupt flag was set afterwards. */
private final case class Ran(outcome: Either[Throwable, ParquetChildProcess.Outcome], interruptedAfter: Boolean)

/** HEL-578 D6: the launcher. Every case that expects a failure asserts the child's own cause (its exit code and what it
 *  printed first), because a child that never started also exits 1. */
class ParquetChildProcessSpec extends AnyWordSpec with Matchers with TempDirectorySupport {

  // the launcher's temp dirs go to a root of this spec's own, so "no temp dir left" is never failed by another test JVM's child
  private val root = newTempDir("hel578-root-")

  private val settings = ParquetTestSupport.settings.copy(tempRoot = Some(root))
  private def settingsFor(mainClass: String) = settings.copy(mainClass = mainClass)

  private val pkg = "com.helio.services.sources.formats."
  private def tmpEntries(): Set[String] = ParquetTestSupport.entriesOf(root)
  private def cwdEntries(): Set[String] = {
    val s = Files.list(Paths.get("."))
    try s.iterator().asScala.map(_.getFileName.toString).toSet finally s.close()
  }
  private def text(o: Outcome): String = o match { case Exited(_, out) => new String(out, UTF_8); case _ => "" }

  /** Runs `body` while a watcher thread records every child process of this JVM, so a test can assert none is left. */
  private def watching[T](body: => T): (T, Vector[ProcessHandle]) = {
    val seen = new ConcurrentHashMap[Long, ProcessHandle]()
    @volatile var stop = false
    val t = new Thread(() => while (!stop) { ProcessHandle.current().children().forEach(h => seen.put(h.pid(), h)); Thread.sleep(10) })
    t.setDaemon(true); t.start()
    try { val r = body; (r, seen.values().asScala.toVector) } finally { stop = true; t.join() }
  }
  private def runInThread(body: => Outcome): (Thread, AtomicReference[Ran]) = {
    val ref = new AtomicReference[Ran]()
    val t = new Thread(() => {
      val o = try Right(body) catch { case e: Throwable => Left(e) }
      ref.set(Ran(o, Thread.currentThread().isInterrupted))
    })
    t.start()
    (t, ref)
  }
  /** Returns once this JVM has a child process (the launcher is then past `start` and into its waits). */
  private def awaitChildProcess(): Vector[ProcessHandle] = {
    val end = System.nanoTime() + 10000000000L
    def children = ProcessHandle.current().children().iterator().asScala.toVector
    while (children.isEmpty && System.nanoTime() < end) Thread.sleep(5)
    children
  }

  private def noneAlive(hs: Vector[ProcessHandle]): Unit = {
    hs should not be empty
    Thread.sleep(200)
    hs.filter(_.isAlive) shouldBe empty
  }

  "ParquetChildProcess" should {

    "start the child with exactly the resource flags and no environment variable" in {
      val flags = text(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "FlagsChild"))).split("\n").toSet
      flags should contain allOf ("-Xmx256m", "-Xss1m", "-XX:MaxDirectMemorySize=64m", "-XX:MaxMetaspaceSize=96m", "-XX:ReservedCodeCacheSize=32m",
        "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData", "-XX:+ExitOnOutOfMemoryError", "-XX:-CreateCoredumpOnCrash",
        "-XX:-DumpReplayDataOnError", "-XX:+DisplayVMOutputToStderr", "-Xlog:disable", "-Djdk.net.hosts.file=/dev/null")
      flags.exists(_.startsWith("-XX:ErrorFile=")) shouldBe true
      flags.exists(_.startsWith("-Djava.io.tmpdir=")) shouldBe true
    }

    "pass nothing of the parent's environment, proved by key name" in {
      sys.env.keySet.exists(k => k != "LD_LIBRARY_PATH") shouldBe true // positive control: the parent has variables
      val keys = text(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "EnvKeysChild"))).split(",").filter(_.nonEmpty).toSet
      (keys - "LD_LIBRARY_PATH") shouldBe empty
    }

    "return the child's exit code and everything it wrote" in {
      val o = launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "ExitCodeChild").copy(extraJvmFlags = Seq("-Dtest.exit=7")))
      o shouldBe a[Exited]
      o.asInstanceOf[Exited].code shouldBe 7
      text(o) shouldBe "[]"
    }

    "kill a child that passes the wall-clock limit, leave no process and no temp dir" in {
      val before = tmpEntries()
      val started = System.nanoTime()
      val (o, hs) = watching(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 1.second)))
      o shouldBe TimedOut
      (System.nanoTime() - started) / 1000000L should be < 6000L // the 1 s limit was honoured, not a longer one
      noneAlive(hs)
      tmpEntries() shouldBe before
    }

    "stop a child that writes past the output cap and kill it" in {
      val (o, hs) = watching(launch(Array.emptyByteArray, Nil, 1000000L, settingsFor(pkg + "FloodChild")))
      o shouldBe OutputTooLarge
      noneAlive(hs)
    }

    "kill the child at once when the waiting caller is interrupted" in {
      val result = new AtomicReference[Outcome]()
      val (_, hs) = watching {
        val t = new Thread(() => result.set(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 60.seconds))))
        t.start(); Thread.sleep(1500); t.interrupt(); t.join(5000)
        t.isAlive shouldBe false
      }
      result.get shouldBe Interrupted
      noneAlive(hs)
    }

    "survive interrupts that keep arriving while it kills the child: Interrupted, never a throw, no process, no temp dir" in {
      val rounds = 10
      // the child handles are taken as soon as each child exists: the kill can be over before a polling watcher looks
      val runs = (1 to rounds).map { _ =>
        val (t, ref) = runInThread(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 60.seconds)))
        val children = awaitChildProcess()
        while (t.isAlive) { t.interrupt(); Thread.sleep(1) } // every wait inside the launcher meets another interrupt
        t.join()
        (ref.get, children)
      }.toVector
      val (ran, hs) = (runs.map(_._1), runs.flatMap(_._2))
      ran.map(_.outcome) shouldBe Vector.fill(rounds)(Right(Interrupted))
      all(ran.map(_.interruptedAfter)) shouldBe true // the caller's interrupt flag is still set when it gets control back
      noneAlive(hs)
      tmpEntries() shouldBe empty
      launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "ExitCodeChild").copy(busyWait = 300.millis)) shouldBe a[Exited] // the slot was released
    }

    "return Interrupted at once, flag kept and nothing started, when the caller arrives already interrupted" in {
      val (t, ref) = runInThread { Thread.currentThread().interrupt(); launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild")) }
      t.join(5000)
      ref.get.outcome shouldBe Right(Interrupted)
      ref.get.interruptedAfter shouldBe true
      tmpEntries() shouldBe empty
    }

    "take nothing from the slot when the caller is interrupted while it waits for it" in {
      val (holder, holderRan) = runInThread(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 2.seconds)))
      awaitChildProcess()
      val (waiter, waiterRan) = runInThread(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(busyWait = 20.seconds)))
      Thread.sleep(300); waiter.interrupt(); waiter.join(5000)
      waiterRan.get.outcome shouldBe Right(Interrupted)
      holder.join(10000)
      holderRan.get.outcome shouldBe Right(TimedOut)
      launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "ExitCodeChild").copy(busyWait = 300.millis)) shouldBe a[Exited]
      tmpEntries() shouldBe empty
    }

    "not deadlock when the child never reads a stdin larger than the pipe, and time out" in {
      val big = new Array[Byte](4 * 1024 * 1024)
      val started = System.nanoTime()
      // run off the test thread: a launcher that writes stdin on its caller never returns, which must fail this test, not hang it
      val o = Await.result(Future(launch(big, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 1.second)))(ExecutionContext.global), 20.seconds)
      o shouldBe TimedOut
      (System.nanoTime() - started) / 1000000L should be < 6000L
    }

    "ignore a broken pipe: the exit code decides" in {
      val o = launch(new Array[Byte](4 * 1024 * 1024), Nil, 100000L, settingsFor(pkg + "ExitWithoutReadingChild"))
      o shouldBe a[Exited]
      o.asInstanceOf[Exited].code shouldBe 0
      text(o) shouldBe "[]"
    }

    "delete its temp dir after a normal exit, a crash and a start failure" in {
      val before = tmpEntries()
      launch(Array.emptyByteArray, Nil, 1000L, settingsFor(pkg + "ExitCodeChild"))
      launch(Array.emptyByteArray, Nil, 1000L, settings.copy(javaCommand = "/nonexistent/java")) shouldBe StartFailed
      tmpEntries() shouldBe before
    }

    "turn a real JVM crash into an exit code, with no crash file in the working directory or the temp dir" in {
      val cwdBefore = cwdEntries(); val tmpBefore = tmpEntries()
      val (o, hs) = watching(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "CrashChild")))
      o shouldBe a[Exited]
      // the child ran and then crashed for real: a failed start prints neither (the JVM's fatal-error banner follows)
      text(o) should (startWith("started\n") and include("A fatal error has been detected"))
      o.asInstanceOf[Exited].code should not be 0
      noneAlive(hs)
      cwdEntries() shouldBe cwdBefore
      tmpEntries() shouldBe tmpBefore
    }

    "let only one child run at a time: a second caller waits, then gets busy" in {
      val first = new AtomicReference[Outcome]()
      val (second, hs) = watching {
        val t = new Thread(() => first.set(launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 3.seconds))))
        t.start(); Thread.sleep(1000)
        val s = launch(Array.emptyByteArray, Nil, 100000L, settingsFor(pkg + "SleepChild").copy(timeout = 3.seconds, busyWait = 300.millis))
        t.join(10000)
        s
      }
      second shouldBe Busy
      first.get shouldBe TimedOut
      hs.size shouldBe 1
    }

    "halt a child itself when nobody ever closes its stdin" in {
      val cp = ParquetTestSupport.testClassPath
      val pb = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString, "-Xmx64m", "-Dhelio.parquetChild.haltMillis=500",
        "-cp", cp, "com.helio.services.sources.formats.ParquetChildMain", "100", "100", "100")
      pb.environment().clear()
      pb.redirectError(ProcessBuilder.Redirect.DISCARD)
      val p = pb.start()
      try {
        p.waitFor(10, TimeUnit.SECONDS) shouldBe true
        p.exitValue() shouldBe ParquetChildMain.ExitHalted
      } finally p.destroyForcibly()
    }
  }
}
