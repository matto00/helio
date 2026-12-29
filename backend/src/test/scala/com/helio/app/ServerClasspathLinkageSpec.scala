package com.helio.app

import java.io.File
import java.net.URLClassLoader
import java.nio.file.{Files, Path, Paths}
import java.util.jar.JarFile

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.jdk.CollectionConverters._
import scala.util.Using

/** HEL-2309: our classes and the Scala libraries they are built on link on the SERVER's class path, without the test
  * dependencies. Slick keeps macro code in classes the server loads, and the byte code verifier then needs
  * `scala-reflect`: without it the server died the first time it listed Outputs, with every other spec green.
  *
  * Linking (which verifies) does not run a class. It finds a class that cannot load, not one that fails when a method
  * reaches a missing class.
  */
class ServerClasspathLinkageSpec extends AnyWordSpec with Matchers {

  /** The libraries checked whole. Others carry optional adapters that do not link by design. */
  private val Checked = Seq("slick", "pekko", "parboiled", "spray-json", "scala-bcrypt")

  private def serverClassPath: Seq[Path] =
    sys.props.get("helio.serverClasspath") match {
      case Some(value) => value.split(File.pathSeparator).toSeq.map(Paths.get(_))
      case None        => fail("helio.serverClasspath is not set; build.sbt passes it to the forked test JVM")
    }

  private def classNames(location: Path): Seq[String] = {
    val entries =
      if (Files.isDirectory(location))
        Using.resource(Files.walk(location))(_.iterator().asScala.map(p => location.relativize(p).toString).toList)
      else Using.resource(new JarFile(location.toFile))(_.entries().asScala.map(_.getName).toList)
    entries
      .filter(e => e.endsWith(".class") && !e.startsWith("META-INF") && !e.endsWith("module-info.class"))
      .map(_.stripSuffix(".class").replace(File.separatorChar, '.').replace('/', '.'))
  }

  "The server's class path" should {

    "link every class of the backend and of the Scala libraries it builds on" in {
      val dependencies = serverClassPath
      val ours         = Paths.get(Main.getClass.getProtectionDomain.getCodeSource.getLocation.toURI)
      val checked      = ours +: dependencies.filter(p => Checked.exists(p.getFileName.toString.startsWith))
      checked.size should be > Checked.size

      // The platform loader as parent: nothing of the test class path is visible.
      Using.resource(new URLClassLoader((ours +: dependencies).map(_.toUri.toURL).toArray, ClassLoader.getPlatformClassLoader)) { loader =>
        val failures = for {
          location <- checked
          name     <- classNames(location)
          failure  <- try { Class.forName(name, false, loader).getDeclaredFields; None }
                      catch { case e: LinkageError => Some(s"$name: $e"); case e: ClassNotFoundException => Some(s"$name: $e") }
        } yield failure
        failures.take(20) shouldBe empty
      }
    }
  }
}
