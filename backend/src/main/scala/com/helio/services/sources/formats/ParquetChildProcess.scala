package com.helio.services.sources.formats

import java.io.{ByteArrayOutputStream, IOException}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.Comparator
import java.util.concurrent.{Semaphore, TimeUnit}
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-578 D6: starts the Parquet child JVM, feeds it the object's bytes, and returns how it ended. Whatever the child
 *  does (runs out of memory, overflows its stack, crashes, hangs, floods stdout) is an [[Outcome]]; this never throws for
 *  it, never leaves the process or its temp dir behind, and never runs two children at once on an instance. */
object ParquetChildProcess {

  /** What the launcher takes from its caller. `classPath` defaults to `java.class.path`: right in prod and `sbt run`,
   *  wrong in forked tests (only sbt's worker jars), where specs pass their class loader's URLs. */
  final case class Settings(
      classPath:     String,
      mainClass:     String,
      javaCommand:   String,
      timeout:       FiniteDuration,
      busyWait:      FiniteDuration,
      extraJvmFlags: Seq[String]
  )

  object Settings {
    def Default: Settings = Settings(
      classPath     = System.getProperty("java.class.path"),
      mainClass     = ParquetChildMain.Name,
      javaCommand   = Paths.get(System.getProperty("java.home"), "bin", "java").toString,
      timeout       = 10.seconds,
      busyWait      = 5.seconds,
      extraJvmFlags = Nil
    )
  }

  sealed trait Outcome
  /** The child ended by itself: its exit code and everything it wrote to stdout (stderr is discarded). */
  final case class Exited(code: Int, stdout: Array[Byte]) extends Outcome
  case object TimedOut      extends Outcome
  case object OutputTooLarge extends Outcome
  /** Another child was running and did not finish within `busyWait`. */
  case object Busy          extends Outcome
  case object StartFailed   extends Outcome
  /** The waiting caller was interrupted; the child was killed. */
  case object Interrupted   extends Outcome

  private val slot = new Semaphore(1, true)

  private val NoLogging = """<configuration><root level="OFF"/></configuration>"""

  /** Runs one child over `input`. `args` go to the child's main; at most `maxOutputBytes` of stdout are kept. */
  def launch(input: Array[Byte], args: Seq[String], maxOutputBytes: Long, settings: Settings): Outcome = {
    val got =
      try slot.tryAcquire(settings.busyWait.toMillis, TimeUnit.MILLISECONDS)
      catch { case _: InterruptedException => Thread.currentThread().interrupt(); return Interrupted }
    if (!got) Busy
    else
      try runHoldingSlot(input, args, maxOutputBytes, settings)
      finally slot.release()
  }

  private def runHoldingSlot(input: Array[Byte], args: Seq[String], maxOutputBytes: Long, settings: Settings): Outcome = {
    val dir =
      try Files.createTempDirectory("helio-parquet-")
      catch { case _: IOException => return StartFailed }
    var process: Process = null
    try {
      Files.write(dir.resolve("logback.xml"), NoLogging.getBytes(StandardCharsets.UTF_8))
      val pb = new ProcessBuilder((Seq(settings.javaCommand) ++ flags(dir) ++ settings.extraJvmFlags ++
        Seq("-cp", settings.classPath, settings.mainClass) ++ args).asJava)
      pb.environment().clear() // no variable of this process reaches the child
      pb.redirectError(ProcessBuilder.Redirect.DISCARD)
      process =
        try pb.start()
        catch { case _: IOException => return StartFailed }
      awaitChild(process, input, maxOutputBytes, settings.timeout)
    } catch {
      case _: IOException => StartFailed
    } finally {
      if (process != null && process.isAlive) { process.destroyForcibly(); process.waitFor(2, TimeUnit.SECONDS) }
      deleteTree(dir)
    }
  }

  private def flags(dir: Path): Seq[String] = Seq(
    "-Xmx256m", "-Xss1m", "-XX:MaxDirectMemorySize=64m", "-XX:MaxMetaspaceSize=96m", "-XX:ReservedCodeCacheSize=32m",
    "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData", "-XX:+ExitOnOutOfMemoryError",
    // a native crash (snappy and zstd are native) must leave nothing in the server's directory: the log goes to the temp dir
    s"-XX:ErrorFile=${dir.resolve("hs_err.log")}", "-XX:-CreateCoredumpOnCrash", "-XX:-DumpReplayDataOnError",
    "-XX:+DisplayVMOutputToStderr", "-Xlog:disable",
    "-Djdk.net.hosts.file=/dev/null", s"-Djava.io.tmpdir=$dir", s"-Dlogback.configurationFile=${dir.resolve("logback.xml")}"
  )

  private def awaitChild(p: Process, input: Array[Byte], maxOutputBytes: Long, timeout: FiniteDuration): Outcome = {
    @volatile var overflow = false
    val captured = new ByteArrayOutputStream()
    // stdin and stdout each have their own thread: a full pipe in either direction cannot deadlock the caller, which
    // only waits, so a timeout or an interrupt kills the child at once
    val writer = daemon("parquet-child-stdin") {
      try { val o = p.getOutputStream; try o.write(input) finally o.close() } // a broken pipe is fine: the exit code decides
      catch { case _: IOException => () }
    }
    val reader = daemon("parquet-child-stdout") {
      val in  = p.getInputStream
      val buf = new Array[Byte](65536)
      try {
        var n = in.read(buf)
        while (n >= 0 && !overflow) {
          if (captured.size.toLong + n > maxOutputBytes) { overflow = true; p.destroyForcibly() }
          else captured.write(buf, 0, n)
          if (!overflow) n = in.read(buf)
        }
      } catch { case _: IOException => () }
    }
    try {
      val finished = p.waitFor(timeout.toMillis, TimeUnit.MILLISECONDS)
      if (!finished) { p.destroyForcibly(); p.waitFor(2, TimeUnit.SECONDS); TimedOut }
      else {
        reader.join(5000)
        if (overflow) OutputTooLarge else Exited(p.exitValue(), captured.toByteArray)
      }
    } catch {
      case _: InterruptedException => p.destroyForcibly(); p.waitFor(2, TimeUnit.SECONDS); Thread.currentThread().interrupt(); Interrupted
    } finally {
      writer.interrupt()
    }
  }

  private def daemon(name: String)(body: => Unit): Thread = {
    val t = new Thread(() => body, name)
    t.setDaemon(true)
    t.start()
    t
  }

  private def deleteTree(dir: Path): Unit =
    try {
      val s = Files.walk(dir)
      try s.sorted(Comparator.reverseOrder[Path]()).iterator().asScala.foreach(p => Files.deleteIfExists(p)) finally s.close()
    } catch { case _: IOException => () }
}
