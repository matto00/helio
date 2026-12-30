package com.helio.testsupport

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import scala.util.Try

/** HEL-2326: CPU time of the HotSpot collector and JIT compiler threads of this process, which `ThreadMXBean` does not list. Read from Linux's `/proc/self/task`
 *  by thread name (the kernel keeps 15 characters). Elsewhere, or if a file cannot be read, the thread is left out. */
object JvmThreadCpu {
  private val tasks: Path = Paths.get("/proc/self/task")

  /** G1's and the parallel workers' names, and the two compilers'. `VM Thread` is not here: it does other work too. */
  private val Names = "(GC Thread#|G1 |C1 CompilerThre|C2 CompilerThre).*".r

  private def text(file: Path): String = new String(Files.readAllBytes(file), UTF_8).trim

  /** Nanoseconds on a CPU so far, by thread id. */
  def read(): Map[String, Long] =
    Option(tasks.toFile.list()).getOrElse(Array.empty[String]).toSeq.flatMap { tid =>
      // A thread may end between the listing and the read.
      Try {
        val task = tasks.resolve(tid)
        Option.when(Names.matches(text(task.resolve("comm"))))(tid -> text(task.resolve("schedstat")).split(' ')(0).toLong)
      }.toOption.flatten
    }.toMap

  /** Nanoseconds since `before`, over the threads present in BOTH readings only: one seen once could bring its whole life with it. */
  def since(before: Map[String, Long]): Long =
    read().iterator.map { case (tid, now) => before.get(tid).fold(0L)(now - _) }.sum
}
