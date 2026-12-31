package com.helio.app

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters._

/** HEL-2337: the heap cap of the local sbt JVM is `backend/.sbt-heap.flags`, named in `backend/.sbtopts`. The fault this guards is the
  * JVM's precedence between a flags file, `JAVA_TOOL_OPTIONS` and `-Xmx`, so it starts a real `java` and asks what it got. */
class SbtHeapCapSpec extends AnyWordSpec with Matchers {

  private val Gib = 1024L * 1024 * 1024

  private val backend: Path =
    Seq(Paths.get(""), Paths.get("backend")).map(_.toAbsolutePath).find(dir => Files.isRegularFile(dir.resolve(".sbtopts")))
      .getOrElse(fail("backend/.sbtopts was not found"))

  private val optionLines = Files.readAllLines(backend.resolve(".sbtopts")).asScala.toSeq.map(_.trim)

  /** What a runner hands to the JVM: the `-J` lines of `.sbtopts`, without the `-J`. */
  private val jvmOptions = optionLines.filter(_.startsWith("-J")).map(_.stripPrefix("-J"))

  private def maxHeap(extra: Seq[String] = Nil, toolOptions: Option[String] = None): Long = {
    val java    = Paths.get(System.getProperty("java.home"), "bin", "java").toString
    val command = java +: (jvmOptions ++ extra ++ Seq("-XX:+PrintFlagsFinal", "-version"))
    val builder = new ProcessBuilder(command.asJava).directory(backend.toFile).redirectErrorStream(true)
    // A developer's or a CI job's own setting must not change the result.
    Seq("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS").foreach(builder.environment().remove(_))
    toolOptions.foreach(builder.environment().put("JAVA_TOOL_OPTIONS", _))
    val process = builder.start()
    val output  = new String(process.getInputStream.readAllBytes(), "UTF-8")
    process.waitFor(30, TimeUnit.SECONDS) shouldBe true
    withClue(output.linesIterator.take(5).mkString("\n"))(process.exitValue() shouldBe 0)
    """MaxHeapSize\s+:?=\s+(\d+)""".r.findFirstMatchIn(output).map(_.group(1).toLong).getOrElse(fail("no MaxHeapSize line"))
  }

  "the JVM options of a plain sbt in backend/" should {
    "cap the heap at 6 GB" in {
      maxHeap() shouldBe 6 * Gib
    }

    "lose to a -Xmx on the command line" in {
      maxHeap(extra = Seq("-Xmx3g")) shouldBe 3 * Gib
    }

    "lose to JAVA_TOOL_OPTIONS" in {
      maxHeap(toolOptions = Some("-Xmx5g")) shouldBe 5 * Gib
    }

    // The official runner drops its own 1 GB default when it sees either, which would change the CI `security` job.
    "leave -Xmx and MaxRAM out of .sbtopts" in {
      optionLines.filter(line => line.contains("-Xmx") || line.contains("MaxRAM")) shouldBe empty
    }
  }
}
