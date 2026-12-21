/** HEL-1442: local-only explicit max heap for the forked test JVMs and the forked `sbt run` JVM. Without it a
  * forked JVM's max heap defaults to 1/4 of physical RAM (16.65 GB on the 62 GB dev box, measured), so several
  * concurrent delivery lanes can each grow to it. CI sets `CI`, so this is empty there and the JVM options are
  * exactly what they were (CI's own per-JVM heap is the runner's 1/4 of 16 GB, ~4 GB); production is untouched
  * because only `Test` and `Compile / run` options use it, never `assembly` or the Dockerfile's runtime flags.
  * One-off override: HELIO_TEST_JVM_XMX=<N>m|<N>g. An invalid value fails when `javaOptions` is evaluated (`show`, `testFull`, `run`), never silently uncapped.
  *
  * Moved out of `build.sbt` unchanged (HEL-527, to keep that file from growing); `build.sbt` calls `LocalJvmHeap.options(sys.env)`.
  */
object LocalJvmHeap {
  def options(env: Map[String, String]): Seq[String] =
    if (env.get("CI").exists(_.nonEmpty)) Seq.empty
    else {
      val heap = env.get("HELIO_TEST_JVM_XMX").filter(_.nonEmpty).getOrElse("3g")
      if (!heap.matches("[1-9][0-9]*[mMgG]")) {
        sys.error(s"HELIO_TEST_JVM_XMX must look like 512m or 3g, got \"$heap\"")
      }
      Seq(s"-Xmx$heap")
    }
}
