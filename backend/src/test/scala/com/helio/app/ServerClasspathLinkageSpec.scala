package com.helio.app

import java.io.File
import java.net.URLClassLoader
import java.nio.file.{Path, Paths}

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.collection.mutable
import scala.util.Using

/** HEL-2309: what the server ships must not lean on the test class path, which is larger. A library only a test
  * dependency brings is present in every spec and absent in production: `scala-reflect` was, and the server died the
  * first time it listed Outputs while the whole suite passed.
  */
class ServerClasspathLinkageSpec extends AnyWordSpec with Matchers {

  private def classPath(property: String): Seq[Path] =
    sys.props.get(property) match {
      case Some(value) => value.split(File.pathSeparator).toSeq.map(Paths.get(_))
      case None        => fail(s"$property is not set; build.sbt passes it to the forked test JVM")
    }

  private def server: Seq[Path] = classPath("helio.serverClasspath")

  private def ours: Path = Paths.get(Main.getClass.getProtectionDomain.getCodeSource.getLocation.toURI)

  /** `slick_2.13-3.5.2.jar` -> `slick_2.13`; our own classes -> `helio-backend`. */
  private def artifact(location: Path): String =
    if (location == ours) "helio-backend" else location.getFileName.toString.replaceFirst("""-\d[^/]*\.jar$""", "")

  private def outer(name: String): String = name.takeWhile(_ != '$')

  /** Mentions of a test-only class that are safe, as (mentioning class, test-only artifact) -> why. Read the class
    * before adding a line: the question is what happens in production when the class is not there.
    */
  private val Reviewed: Map[(String, String), String] = Map(
    ("ch.qos.logback.core.rolling.RollingPolicyBase", "xz") ->
      "asks by name whether XZ is loadable, only for a rolled file named *.xz, and falls back to GZ; logback.xml rolls no file",
    ("ch.qos.logback.core.rolling.helper.XZCompressionStrategy", "xz") ->
      "created only by that XZ branch",
    ("net.logstash.logback.decorate.yaml.YamlFeatureJsonGeneratorDecorator", "jackson-dataformat-yaml") ->
      "a YAML log format, used only when logback.xml configures it; ours writes JSON",
    ("net.logstash.logback.decorate.yaml.YamlJsonFactoryDecorator", "jackson-dataformat-yaml") ->
      "the same YAML log format",
    ("scala.runtime.ScalaRunTime", "scala-xml_2.13") ->
      "compares superclass NAMES with scala.xml.Node when printing a value; loads nothing",
    ("scala.reflect.internal.Definitions", "scala-xml_2.13") ->
      "getModuleIfDefined: answers no-symbol when scala-xml is absent, and only the reflection compiler asks"
  )

  "The server's class path" should {

    "mention no class that only the test class path has, beyond the reviewed cases" in {
      val serverClasses = mutable.HashSet.empty[String]
      (ours +: server).foreach(ClassFileNames.foreachClass(_)((name, _) => serverClasses += name))

      val testOnly = mutable.HashMap.empty[String, String]
      classPath("helio.testClasspath").filterNot(server.contains).filter(_ != ours).foreach { location =>
        ClassFileNames.foreachClass(location)((name, _) => if (!serverClasses(name)) testOnly(name) = artifact(location))
      }
      testOnly.size should be > 1000

      val found = mutable.TreeMap.empty[(String, String), mutable.TreeSet[String]]
      (ours +: server).foreach { location =>
        ClassFileNames.foreachClass(location) { (name, open) =>
          ClassFileNames.mentioned(open()).foreach { target =>
            testOnly.get(target).foreach(from => found.getOrElseUpdate((outer(name), from), mutable.TreeSet.empty) += target)
          }
        }
        ClassFileNames.configured(location).foreach { case (resource, target) =>
          testOnly.get(target).foreach(from => found.getOrElseUpdate((resource, from), mutable.TreeSet.empty) += target)
        }
      }

      val unreviewed = found.toSeq.collect { case (pair, targets) if !Reviewed.contains(pair) => s"$pair mentions ${targets.take(3).mkString(", ")}" }
      unreviewed shouldBe empty
      withClue("reviewed lines nothing mentions any more: ") { Reviewed.keySet.diff(found.keySet) shouldBe empty }
    }

    /** The libraries linked whole. Others carry optional adapters that do not link by design. */
    "link every class of the backend and of the Scala libraries it builds on" in {
      val linked  = Seq("slick", "pekko", "parboiled", "spray-json", "scala-bcrypt")
      val checked = ours +: server.filter(p => linked.exists(artifact(p).startsWith))
      checked.size should be > linked.size

      // The platform loader as parent: nothing of the test class path is visible. Linking verifies and runs nothing.
      Using.resource(new URLClassLoader((ours +: server).map(_.toUri.toURL).toArray, ClassLoader.getPlatformClassLoader)) { loader =>
        val failures = mutable.ListBuffer.empty[String]
        checked.foreach { location =>
          ClassFileNames.foreachClass(location) { (name, _) =>
            try Class.forName(name, false, loader).getDeclaredFields
            catch { case e @ (_: LinkageError | _: ClassNotFoundException) => failures += s"$name: $e" }
          }
        }
        failures.take(20) shouldBe empty
      }
    }
  }
}
