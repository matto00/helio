package com.helio.spark

import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.regex.Pattern

import io.airlift.compress.Compressor
import org.apache.curator.framework.CuratorFrameworkFactory
import org.apache.curator.retry.RetryOneTime
import org.apache.orc.CompressionKind
import org.apache.orc.impl.OrcCodecPool
import org.apache.zookeeper.ZooKeeper
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1893: proves the overridden aircompressor and ZooKeeper jars link with their Spark-line consumers (ORC 1.9
  * and Curator 2.13), which were built against aircompressor 0.27 and ZooKeeper 3.6.
  */
class TransitiveJarLinkageSpec extends AnyWordSpec with Matchers {

  private def jarFileName(clazz: Class[_]): String = {
    val location = clazz.getProtectionDomain.getCodeSource.getLocation.getPath
    location.substring(location.lastIndexOf('/') + 1)
  }

  private def versionOf(jar: String, artifact: String): (Int, Int, Int) = {
    val pattern = (Pattern.quote(artifact) + """-(\d+)\.(\d+)(?:\.(\d+))?\.jar""").r
    jar match {
      case pattern(major, minor, patch) => (major.toInt, minor.toInt, Option(patch).fold(0)(_.toInt))
      case other                        => fail(s"unrecognised $artifact jar name: $other")
    }
  }

  private def roundTrip(kind: CompressionKind): Unit = {
    val payload = Array.tabulate[Byte](200000)(i => ((i / 7) % 61).toByte)
    val codec   = OrcCodecPool.getCodec(kind)
    try {
      val compressed = ByteBuffer.allocate(payload.length)
      val overflow   = ByteBuffer.allocate(payload.length)
      val fit        = codec.compress(ByteBuffer.wrap(payload), compressed, overflow, codec.getDefaultOptions)
      withClue(s"$kind payload must compress into the primary buffer") { fit shouldBe true }
      compressed.flip()
      compressed.remaining() should be < payload.length

      val restored = ByteBuffer.allocate(payload.length)
      // ORC's decompress leaves `restored` ready to read (position 0, limit = decompressed length).
      codec.decompress(compressed, restored)
      val bytes = new Array[Byte](restored.remaining())
      restored.get(bytes)
      bytes shouldBe payload
    } finally OrcCodecPool.returnCodec(kind, codec)
  }

  "ORC's aircompressor-backed codecs" should {

    "round-trip LZ4 and SNAPPY payloads through the aircompressor jar on the classpath" in {
      roundTrip(CompressionKind.LZ4)
      roundTrip(CompressionKind.SNAPPY)
    }

    "run on io.airlift aircompressor >= 2.0.3 (GHSA-vx9q-rhv9-3jvg fix)" in {
      val jar = jarFileName(classOf[Compressor])
      withClue(s"resolved aircompressor jar: $jar") {
        Ordering[(Int, Int, Int)].gteq(versionOf(jar, "aircompressor"), (2, 0, 3)) shouldBe true
      }
    }
  }

  "Curator 2.13 on the ZooKeeper client jar" should {

    "build a ZooKeeper handle, start and close with no LinkageError" in {
      val closedPort = { val s = new ServerSocket(0); val p = s.getLocalPort; s.close(); p }
      val client = CuratorFrameworkFactory.newClient(s"127.0.0.1:$closedPort", 1000, 1000, new RetryOneTime(10))
      try {
        client.start()
        // Curator connects on background threads, where a LinkageError would only be logged; building the handle
        // here, on the test thread, makes the check non-vacuous.
        val handle = client.getZookeeperClient.getZooKeeper
        handle should not be null
        handle.getClass.getName shouldBe "org.apache.zookeeper.ZooKeeper"
      } finally client.close()
    }

    "run on org.apache.zookeeper >= 3.8.6 (GHSA-7286-pgfv-vxvh, GHSA-r978-9m6m-6gm6 fixes)" in {
      val jar = jarFileName(classOf[ZooKeeper])
      withClue(s"resolved zookeeper jar: $jar") {
        Ordering[(Int, Int, Int)].gteq(versionOf(jar, "zookeeper"), (3, 8, 6)) shouldBe true
      }
    }
  }
}
