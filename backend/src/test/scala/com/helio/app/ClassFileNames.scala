package com.helio.app

import java.io.{DataInputStream, File, InputStream}
import java.nio.file.{Files, Path}
import java.util.jar.JarFile

import scala.jdk.CollectionConverters._
import scala.util.Using

/** HEL-2309: the classes of a jar or class directory, and the class names a class file mentions. */
object ClassFileNames {

  private val Descriptor = """L([A-Za-z0-9_$/]+)[;<]""".r

  /** Calls `visit` with the dotted name and an opener of every class under `location`. */
  def foreachClass(location: Path)(visit: (String, () => InputStream) => Unit): Unit = {
    def isClass(e: String) = e.endsWith(".class") && !e.startsWith("META-INF") && !e.endsWith("module-info.class")
    def dotted(e: String)  = e.stripSuffix(".class").replace(File.separatorChar, '.').replace('/', '.')
    if (Files.isDirectory(location))
      Using.resource(Files.walk(location)) { walk =>
        walk.iterator().asScala.filter(Files.isRegularFile(_)).foreach { file =>
          val entry = location.relativize(file).toString
          if (isClass(entry)) visit(dotted(entry), () => Files.newInputStream(file))
        }
      }
    else
      Using.resource(new JarFile(location.toFile)) { jar =>
        jar.entries().asScala.filter(e => isClass(e.getName)).foreach(e => visit(dotted(e.getName), () => jar.getInputStream(e)))
      }
  }

  private val ClassLikeToken = """[A-Za-z_][A-Za-z0-9_$]*(\.[A-Za-z_$][A-Za-z0-9_$]*)+""".r

  /** Dotted names in the service files and configuration resources under `location`: the other way a class is loaded by
    * name (Slick's pool, Pekko's `reference.conf`, `ServiceLoader`, `logback.xml`).
    */
  def configured(location: Path): Set[(String, String)] = {
    // META-INF/maven holds build descriptors that nothing reads at run time.
    def isConfig(e: String) =
      !e.startsWith("META-INF/maven/") &&
        (e.startsWith("META-INF/services/") || e.endsWith(".conf") || e.endsWith(".xml") || e.endsWith(".properties"))
    def names(e: String, in: InputStream) =
      Using.resource(in)(s => ClassLikeToken.findAllIn(new String(s.readAllBytes(), "UTF-8")).map(e -> _).toList)
    if (Files.isDirectory(location))
      Using.resource(Files.walk(location)) { walk =>
        walk.iterator().asScala.filter(Files.isRegularFile(_)).toList.flatMap { file =>
          val entry = location.relativize(file).toString.replace(File.separatorChar, '/')
          if (isConfig(entry)) names(entry, Files.newInputStream(file)) else Nil
        }.toSet
      }
    else
      Using.resource(new JarFile(location.toFile)) { jar =>
        jar.entries().asScala.filter(e => isConfig(e.getName)).toList.flatMap(e => names(e.getName, jar.getInputStream(e))).toSet
      }
  }

  /** Every name in the constant pool that can make the JVM, or the code, look a class up: class entries, descriptor and
    * signature types (the verifier loads those), and string constants (a class loaded by name).
    */
  def mentioned(classFile: InputStream): Set[String] = Using.resource(new DataInputStream(classFile)) { in =>
    in.skipNBytes(8)
    val count    = in.readUnsignedShort()
    val utf      = new Array[String](count)
    val byIndex  = Array.newBuilder[Int]
    var i        = 1
    while (i < count) {
      in.readUnsignedByte() match {
        case 1              => utf(i) = in.readUTF()
        case 7 | 8          => byIndex += in.readUnsignedShort()
        case 16 | 19 | 20   => in.skipNBytes(2)
        case 15             => in.skipNBytes(3)
        case 5 | 6          => in.skipNBytes(8); i += 1
        case 3 | 4 | 9 | 10 | 11 | 12 | 17 | 18 => in.skipNBytes(4)
        case tag            => sys.error(s"unknown constant pool tag $tag")
      }
      i += 1
    }
    val names = byIndex.result().iterator.map(utf(_)).map(_.replace('/', '.'))
    val types = utf.iterator.filter(_ != null).flatMap(s => Descriptor.findAllMatchIn(s).map(_.group(1).replace('/', '.')))
    (names ++ types).toSet
  }
}
