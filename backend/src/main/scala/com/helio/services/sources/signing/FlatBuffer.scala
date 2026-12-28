package com.helio.services.sources.signing

import org.apache.pekko.util.ByteString

/** HEL-2271 (design D4): a body COPIED into one flat array as it arrives, so the memory it holds is the array, in whatever pieces the sender
 *  chose. (Appending chunks keeps one object per chunk: 2 MiB in one-byte chunks held 105 MiB.) The array starts at `initial`, which the
 *  caller has already reserved, and doubles up to `max`; a new array is reserved (at the heap it takes, [[FlatBuffer.heapBytes]]) before it
 *  is made and the old one released after the copy. No array is charged less than `floor`, so a body whose reservation is a floor keeps it
 *  even once it is copied to an array of its own size.
 *  Used by one stream stage at a time. */
final class FlatBuffer(initial: Int, max: Int, reserve: Long => Boolean, unreserve: Long => Unit, floor: Long = 0L) {

  private var array  = new Array[Byte](initial)
  private var length = 0

  def capacity: Int = array.length

  /** Throws [[FlatBuffer.TooLarge]] past `max` and [[FlatBuffer.NoCapacity]] when the larger array cannot be reserved. */
  def append(chunk: ByteString): FlatBuffer = {
    val needed = length.toLong + chunk.length
    if (needed > max) throw FlatBuffer.TooLarge
    if (needed > array.length) {
      var next = math.max(array.length, 1).toLong
      while (next < needed) next *= 2
      resize(math.min(next, max.toLong).toInt)
    }
    chunk.copyToArray(array, length, chunk.length)
    length = needed.toInt
    this
  }

  /** The body, wrapping the array. An array much larger than the body is first replaced by one of its own size: the reservation of the body
   *  ends before the parse, which is priced on the body's length. */
  def result(): ByteString = {
    if (array.length - length > array.length / 8) resize(length)
    ByteString.fromArrayUnsafe(array, 0, length)
  }

  private def weight(size: Int): Long = math.max(FlatBuffer.heapBytes(size), floor)

  /** A copy to a smaller array of the same weight (under the floor) leaves the reservation as it is. */
  private def resize(size: Int): Unit = {
    val was = weight(array.length)
    val now = weight(size)
    if (now != was && !reserve(now)) throw FlatBuffer.NoCapacity
    val to = new Array[Byte](size)
    System.arraycopy(array, 0, to, 0, length)
    array = to
    if (now != was) unreserve(was)
  }
}

object FlatBuffer {
  import scala.util.control.NoStackTrace

  private val Region      = 1024 * 1024
  private val ArrayHeader = 16

  /** What an array of `size` bytes takes from the heap, which is what is reserved for it. G1 (1 MiB regions at the production heap of
   *  1536 MB) gives an array of half a region or more whole regions of its own: 1 MiB of bytes takes 2 MiB, 2 MiB takes 3 (measured). */
  def heapBytes(size: Int): Long =
    if (size < Region / 2) size.toLong else ((size.toLong + ArrayHeader + Region - 1) / Region) * Region

  case object TooLarge   extends RuntimeException with NoStackTrace
  case object NoCapacity extends RuntimeException with NoStackTrace
}
