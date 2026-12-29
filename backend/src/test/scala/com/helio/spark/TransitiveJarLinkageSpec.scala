package com.helio.spark

import java.io.{ByteArrayInputStream, ByteArrayOutputStream, DataInputStream}
import java.util.regex.Pattern

import io.airlift.compress.Compressor
import org.apache.hadoop.conf.Configuration
import org.apache.parquet.hadoop.codec.Lz4RawCodec
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1893, HEL-1367: the version floors of two libraries Parquet reads through, on the resolved class path.
  * aircompressor is overridden above the version parquet-hadoop was built against, so its link is driven through
  * Parquet's own `LZ4_RAW` codec. lz4-java's link (Hadoop's `LZ4` codec) is read in `ParquetRowsSpec`.
  */
class TransitiveJarLinkageSpec extends AnyWordSpec with Matchers {

  private def jarPath(clazz: Class[_]): String = clazz.getProtectionDomain.getCodeSource.getLocation.getPath

  private def versionOf(path: String, artifact: String): (Int, Int, Int) = {
    val jar     = path.substring(path.lastIndexOf('/') + 1)
    val pattern = (Pattern.quote(artifact) + """-(\d+)\.(\d+)(?:\.(\d+))?\.jar""").r
    jar match {
      case pattern(major, minor, patch) => (major.toInt, minor.toInt, Option(patch).fold(0)(_.toInt))
      case other                        => fail(s"unrecognised $artifact jar name: $other (from $path)")
    }
  }

  private def requireAtLeast(path: String, artifact: String, floor: (Int, Int, Int)): Unit =
    withClue(s"resolved $artifact jar: $path") {
      Ordering[(Int, Int, Int)].gteq(versionOf(path, artifact), floor) shouldBe true
    }

  "Parquet's LZ4_RAW codec" should {

    "round-trip a payload through the aircompressor jar on the class path" in {
      val codec = new Lz4RawCodec
      codec.setConf(new Configuration)
      val payload = Array.tabulate[Byte](200000)(i => ((i / 7) % 61).toByte)

      val sink = new ByteArrayOutputStream
      val out  = codec.createOutputStream(sink)
      out.write(payload)
      out.finish()
      out.close()
      sink.size() should be < payload.length

      // As Parquet reads a page: one read of the whole uncompressed size (the codec is a block codec, not a stream).
      val restored = new Array[Byte](payload.length)
      val in       = new DataInputStream(codec.createInputStream(new ByteArrayInputStream(sink.toByteArray)))
      try in.readFully(restored)
      finally in.close()
      restored shouldBe payload
    }

    "run on io.airlift aircompressor >= 2.0.3 (GHSA-vx9q-rhv9-3jvg fix)" in {
      requireAtLeast(jarPath(classOf[Compressor]), "aircompressor", (2, 0, 3))
    }
  }

  "Parquet's LZ4 codec" should {

    "run on at.yawk.lz4 lz4-java >= 1.11.4 (GHSA-mcr4-qmvw-px4g fix)" in {
      // By name: nothing compiles against it, so a missing jar fails here (and in ParquetRowsSpec) rather than the build.
      val location = jarPath(Class.forName("net.jpountz.lz4.LZ4Factory"))
      requireAtLeast(location, "lz4-java", (1, 11, 4))
      location should include("/at/yawk/lz4/")
    }
  }
}
