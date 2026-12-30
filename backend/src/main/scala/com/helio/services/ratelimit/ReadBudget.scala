package com.helio.services.ratelimit

import java.util.concurrent.ConcurrentHashMap

/** HEL-2276 D7/D13: the joint reads an account may still make, per backend instance: a token bucket that refills at
 *  `perSecond` up to `burst`. A request is charged as a whole or refused as a whole; a refusal charges nothing. A request
 *  costs one per read, and more for a sorted or filtered read of a large table (`JointReadPrice`), so it can cost more
 *  than the bucket ever holds: it passes when the bucket holds its price OR is full, and the price is taken in full, below
 *  zero if need be, so the long-run rate stays `perSecond`. The numbers are constructor values, not settings (the owner's
 *  cap is 1,200 a minute, burst 200). */
final class ReadBudget(perSecond: Double = 20.0, burst: Int = 200, nanoTime: () => Long = () => System.nanoTime()) {

  private final case class Bucket(tokens: Double, at: Long)

  private val buckets = new ConcurrentHashMap[String, Bucket]()

  /** `Right` when `reads` were charged; `Left(seconds)` until they could be. */
  def tryTake(account: String, reads: Int): Either[Long, Unit] = {
    var outcome: Either[Long, Unit] = Right(())
    buckets.compute(account, (_, before) => {
      val now    = nanoTime()
      val tokens = if (before == null) burst.toDouble
                   else math.min(burst.toDouble, before.tokens + (now - before.at) / 1e9 * perSecond)
      val needed = math.min(reads, burst)
      if (needed <= tokens) Bucket(tokens - reads, now)
      else {
        outcome = Left(math.max(1L, math.ceil((needed - tokens) / perSecond).toLong))
        Bucket(tokens, now)
      }
    })
    outcome
  }
}
