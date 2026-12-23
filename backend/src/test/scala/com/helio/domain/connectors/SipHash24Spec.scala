package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2215 D9 round 3: [[SipHash24]] against the published SipHash-2-4 test vectors (Aumasson and Bernstein's reference `vectors.h`: key bytes 00 01 .. 0f, the
 *  message of length n is bytes 00 01 .. n-1; 64-bit output), so the implementation is the real keyed hash and not a lookalike. */
class SipHash24Spec extends AnyWordSpec with Matchers {

  /** The key 000102..0f as the two little-endian words the reference code reads. */
  private val K0 = 0x0706050403020100L
  private val K1 = 0x0f0e0d0c0b0a0908L

  private val Vectors = Vector(
    0x726fdb47dd0e0e31L, 0x74f839c593dc67fdL, 0x0d6c8009d9a94f5aL, 0x85676696d7fb7e2dL, 0xcf2794e0277187b7L,
    0x18765564cd99a68dL, 0xcbc9466e58fee3ceL, 0xab0200f58b01d137L, 0x93f5f5799a932462L
  )

  private def hash(n: Int): Long = {
    val h = new SipHash24(K0, K1)
    (0 until n).foreach(h.update)
    h.finish()
  }

  "SipHash24" should {
    "match the published vectors for messages of 0 to 8 bytes (the last, 8 bytes, closes one whole block)" in {
      Vectors.zipWithIndex.foreach { case (expected, n) => withClue(s"length $n: ")(hash(n) shouldBe expected) }
    }

    "be reusable after reset, with the same answer" in {
      val h = new SipHash24(K0, K1)
      (0 until 5).foreach(h.update); h.finish()
      h.reset()
      (0 until 5).foreach(h.update)
      h.finish() shouldBe Vectors(5)
    }

    "give a different hash under a different key" in {
      val other = new SipHash24(K0 + 1, K1)
      (0 until 8).foreach(other.update)
      other.finish() should not be Vectors(8)
    }

    "agree with a second implementation (Guava's SipHash-2-4) over longer messages, when it is on the test class path" in {
      val guava = try Some(Class.forName("com.google.common.hash.Hashing")) catch { case _: ClassNotFoundException => None }
      guava match {
        case None => cancel("Guava is not on the test class path")
        case Some(hashing) =>
          val make = hashing.getMethod("sipHash24", classOf[Long], classOf[Long])
          (0 to 70).foreach { n =>
            val bytes    = Array.tabulate[Byte](n)(i => (i * 7 + 3).toByte)
            val function = make.invoke(null, Long.box(K0), Long.box(K1))
            val expected = Class.forName("com.google.common.hash.HashFunction").getMethod("hashBytes", classOf[Array[Byte]]).invoke(function, bytes)
            val asLong = Class.forName("com.google.common.hash.HashCode").getMethod("asLong").invoke(expected) match {
              case l: java.lang.Long => l.longValue
              case other             => fail(s"asLong returned $other")
            }
            val h        = new SipHash24(K0, K1)
            bytes.foreach(b => h.update(b & 0xff))
            withClue(s"length $n: ")(h.finish() shouldBe asLong)
          }
      }
    }
  }
}
