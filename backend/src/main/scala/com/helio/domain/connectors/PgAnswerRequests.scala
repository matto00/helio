package com.helio.domain.connectors

import scala.collection.mutable

/** HEL-2346: what kind of request an answer belongs to. `Main` is a statement's first, `Fetch` asks for more of its rows, `Lookup` is a
 *  request the driver makes on its own while the statement is open. */
private[connectors] sealed trait PgRequest
private[connectors] object PgRequest {
  case object Main   extends PgRequest
  case object Fetch  extends PgRequest
  case object Lookup extends PgRequest
  case object Other  extends PgRequest
}

/** HEL-2346: the requests the driver sends on one connection, from the login's ready-for-query on, so that each answer is known. Used on
 *  the connection's thread only. `onRequest` is told of each request as it is sent. */
private[connectors] final class PgAnswerRequests(onRequest: PgRequest => Unit) {

  private var tracking = false
  private val open     = mutable.Queue.empty[PgRequest]

  private var inStatement = false
  private var mainSent    = false
  private var hasBind     = false
  private var hasExecute  = false

  // The longest cell of each column of the open statement; empty while unknown.
  private var columns = Array.emptyIntArray

  // The position in the bytes sent: a type byte, four size bytes, then the body.
  private var lengthLeft = 0
  private var size       = 0
  private var bodyLeft   = 0

  def loggedIn: Boolean        = tracking
  def loginDone(): Unit        = tracking = true
  def awaiting: Boolean        = open.nonEmpty
  def current: PgRequest       = open.headOption.getOrElse(PgRequest.Other)
  def answered(): Unit         = if (open.nonEmpty) { open.dequeue(); () }

  def openStatement(): Unit = {
    inStatement = true
    mainSent = false
    columns = Array.emptyIntArray
  }

  def closeStatement(): Unit = {
    inStatement = false
    columns = Array.emptyIntArray
  }

  def describedColumns(longest: Array[Int]): Unit = columns = longest

  def longestCell(column: Int): Int = if (column < columns.length) columns(column) else Int.MaxValue

  def sent(bytes: Array[Byte], offset: Int, length: Int): Unit =
    if (tracking) {
      var i   = offset
      val end = offset + length
      while (i < end) {
        if (bodyLeft > 0) {
          val skipped = math.min(bodyLeft, end - i)
          bodyLeft -= skipped
          i += skipped
        } else if (lengthLeft > 0) {
          size = size << 8 | (bytes(i) & 0xff)
          lengthLeft -= 1
          if (lengthLeft == 0) bodyLeft = math.max(size - 4, 0)
          i += 1
        } else {
          message((bytes(i) & 0xff).toChar)
          lengthLeft = 4
          size = 0
          i += 1
        }
      }
    }

  private def message(kind: Char): Unit = kind match {
    case 'B' => hasBind = true
    case 'E' => hasExecute = true
    case 'Q' | 'F' => request(PgRequest.Other)
    case 'S' => request(synced())
    case _   => ()
  }

  private def request(sent: PgRequest): Unit = {
    open.enqueue(sent)
    onRequest(sent)
  }

  private def synced(): PgRequest = {
    val request =
      if (!inStatement) PgRequest.Other
      else if (hasBind) {
        val first = !mainSent
        mainSent = true
        if (first) PgRequest.Main else PgRequest.Lookup
      } else if (hasExecute) PgRequest.Fetch
      else PgRequest.Other
    hasBind = false
    hasExecute = false
    request
  }
}
