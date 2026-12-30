package com.helio.infrastructure.persistence.pipelines

import java.util.LinkedHashMap
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-2276 D13: answers remembered in memory, each under the mark of the rows it was counted from. Callers that arrive
 *  while a count is under way share it; a failed count is not kept; past `max` answers the oldest goes. */
private[persistence] final class RememberedCounts[K, M](max: Int = 5000) {

  private final class Held(val mark: M, val answer: Future[Int])

  // Insertion order: a key counted again is taken out first, so it goes to the end.
  private val held = new LinkedHashMap[K, Held]()

  /** The answer (finished or under way) already held for `key` under the same `mark`, else `count`. */
  def apply(key: K, mark: M)(count: => Future[Int])(implicit ec: ExecutionContext): Future[Int] = {
    val asked = Promise[Int]()
    val (entry, mine) = synchronized {
      val found = held.get(key)
      if (found != null && found.mark == mark) (found, false)
      else {
        val fresh = new Held(mark, asked.future)
        held.remove(key)
        held.put(key, fresh)
        if (held.size > max) {
          val oldest = held.keySet.iterator
          oldest.next()
          oldest.remove()
        }
        (fresh, true)
      }
    }
    if (mine) {
      asked.completeWith(Future.delegate(count).recoverWith { case e =>
        synchronized { held.remove(key, entry); () }
        Future.failed(e)
      })
    }
    entry.answer
  }
}
