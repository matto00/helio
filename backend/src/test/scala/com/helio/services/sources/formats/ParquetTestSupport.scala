package com.helio.services.sources.formats

import java.io.File
import java.net.URLClassLoader
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters._

/** Shared by the HEL-578 specs: fixture bytes and the class path a forked test JVM must hand the Parquet child.
 *  A forked test JVM's `java.class.path` holds only sbt's worker jars, so the child's class path is its URLClassLoader's
 *  URLs; production uses the default (`java.class.path`), which the built-image check (`ParquetReadCheck`) proves. */
object ParquetTestSupport {

  private val FixtureDir = Paths.get("src", "test", "resources", "hel578")

  def fixture(name: String): Array[Byte] = Files.readAllBytes(FixtureDir.resolve(name))

  lazy val testClassPath: String = {
    var loader: ClassLoader = getClass.getClassLoader
    val urls = Vector.newBuilder[String]
    while (loader != null) {
      loader match {
        case u: URLClassLoader => u.getURLs.foreach(url => urls += new File(url.toURI).getPath)
        case _                 => ()
      }
      loader = loader.getParent
    }
    urls.result().mkString(File.pathSeparator)
  }

  /** The production child settings with the test class path. */
  def settings: ParquetChildProcess.Settings = ParquetChildProcess.Settings.Default.copy(classPath = testClassPath)

  def settingsFor(mainClass: String): ParquetChildProcess.Settings = settings.copy(mainClass = mainClass)

  /** What is in `root`, the directory of a spec's own (`newTempDir`) that its launcher settings use for temp dirs. A spec that
   *  asserts "no temp dir left" lists this, not the shared /tmp, where another test JVM's live child would fail it. */
  def entriesOf(root: Path): Set[String] = {
    val s = Files.list(root)
    try s.iterator().asScala.map(_.getFileName.toString).toSet finally s.close()
  }
}
