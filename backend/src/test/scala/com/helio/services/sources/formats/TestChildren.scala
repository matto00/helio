package com.helio.services.sources.formats

import java.lang.management.ManagementFactory
import scala.jdk.CollectionConverters._

/** HEL-578: test-only child mains, run by `ParquetChildProcess` in place of `ParquetChildMain`. They live in the
 *  test jar, which `ParquetTestSupport.testClassPath` puts on the child's class path. Each prints a marker first so a
 *  test can tell "the child ran and then did X" from "the child never started" (both can exit 1). */
object SleepChild {
  def main(args: Array[String]): Unit = { println("started"); System.out.flush(); Thread.sleep(600000L) }
}

/** Exits 0 after printing exactly `-Dtest.output`: a child whose footer figures understate what it writes. */
object PrintChild {
  def main(args: Array[String]): Unit = { print(System.getProperty("test.output", "[]")); System.out.flush() }
}

/** Never reads stdin and exits at once: the parent's writer meets a broken pipe. */
object ExitWithoutReadingChild {
  def main(args: Array[String]): Unit = { print("[]"); System.out.flush() }
}

/** Exits with the code in `-Dtest.exit`, after printing a valid-looking empty array. */
object ExitCodeChild {
  def main(args: Array[String]): Unit = { print("[]"); System.out.flush(); sys.exit(Integer.getInteger("test.exit", 0)) }
}

/** A real JVM crash (SIGSEGV), after a marker. */
object CrashChild {
  def main(args: Array[String]): Unit = {
    println("started"); System.out.flush()
    val cls = Class.forName("sun.misc.Unsafe")
    val f   = cls.getDeclaredField("theUnsafe")
    f.setAccessible(true)
    cls.getMethod("putAddress", classOf[Long], classOf[Long]).invoke(f.get(null), Long.box(0L), Long.box(1L))
    Thread.sleep(5000L)
  }
}

/** Writes output without end. */
object FloodChild {
  def main(args: Array[String]): Unit = {
    val chunk = Array.fill[Byte](65536)('x')
    println("started"); System.out.flush()
    while (true) { System.out.write(chunk); System.out.flush() }
  }
}

/** Prints its own environment variable NAMES, comma separated (never a value). */
object EnvKeysChild {
  def main(args: Array[String]): Unit = print(System.getenv().keySet().asScala.toVector.sorted.mkString(","))
}

/** Prints the JVM arguments it was started with. */
object FlagsChild {
  def main(args: Array[String]): Unit = print(ManagementFactory.getRuntimeMXBean.getInputArguments.asScala.mkString("\n"))
}
