package com.helio.domain.connectors

/** SipHash-2-4 (Aumasson and Bernstein), the keyed 64-bit hash, written byte by byte so a scanner can feed it a string as it reads it. HEL-2215 D9 round 3:
 *  [[JsonValueScan]] hashes object keys with a key drawn at random once per process, so a sender cannot choose keys that share a hash (the unkeyed FNV-1a it
 *  replaced could be collided offline, which made the distinct-key count, and the parse estimate with it, too low).
 *
 *  One instance is single-threaded state: [[reset]], any number of [[update]], then [[finish]]. Checked against the published test vectors
 *  (`SipHash24Spec`). */
private[connectors] final class SipHash24(k0: Long, k1: Long) {
  private var v0, v1, v2, v3 = 0L
  private var word           = 0L // the bytes of the current 8-byte block read so far, little endian
  private var inWord         = 0
  private var length         = 0

  reset()

  def reset(): Unit = {
    v0 = k0 ^ 0x736f6d6570736575L
    v1 = k1 ^ 0x646f72616e646f6dL
    v2 = k0 ^ 0x6c7967656e657261L
    v3 = k1 ^ 0x7465646279746573L
    word = 0L; inWord = 0; length = 0
  }

  /** Feeds one byte (0 to 255). */
  def update(b: Int): Unit = {
    word |= (b & 0xffL) << (8 * inWord)
    inWord += 1; length += 1
    if (inWord == 8) { compress(word); word = 0L; inWord = 0 }
  }

  /** The 64-bit hash of the bytes fed since [[reset]]; the instance must be [[reset]] before it is used again. */
  def finish(): Long = {
    val last = ((length & 0xffL) << 56) | word
    compress(last)
    v2 ^= 0xffL
    round(); round(); round(); round()
    v0 ^ v1 ^ v2 ^ v3
  }

  private def compress(w: Long): Unit = { v3 ^= w; round(); round(); v0 ^= w }

  private def round(): Unit = {
    v0 += v1; v1 = java.lang.Long.rotateLeft(v1, 13); v1 ^= v0; v0 = java.lang.Long.rotateLeft(v0, 32)
    v2 += v3; v3 = java.lang.Long.rotateLeft(v3, 16); v3 ^= v2
    v0 += v3; v3 = java.lang.Long.rotateLeft(v3, 21); v3 ^= v0
    v2 += v1; v1 = java.lang.Long.rotateLeft(v1, 17); v1 ^= v2; v2 = java.lang.Long.rotateLeft(v2, 32)
  }
}
