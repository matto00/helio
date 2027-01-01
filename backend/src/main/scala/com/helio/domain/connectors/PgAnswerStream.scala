package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import java.io.{FilterOutputStream, IOException, InputStream, OutputStream}
import java.util.{Arrays, Objects}

/** HEL-2346: the input the PostgreSQL driver reads from. Each read is walked by [[PgAnswerCheck]] before the driver gets it; nothing is
 *  read ahead, but the walk may keep the last bytes of a read for the next one. `skip` is inherited, so it reads through here too. After
 *  a refusal every later read fails.
 *
 *  `plain` is the socket's own stream: its first byte may be the one-byte reply to the TLS request, which is handed over alone for the
 *  driver to judge. */
private[connectors] final class PgAnswerStream(in: InputStream, val limits: PgAnswerLimits, plain: Boolean) extends InputStream {

  private val held                 = new PgAnswerHeld(limits)
  private val requests             = new PgAnswerRequests(held.sent)
  private val check                = new PgAnswerCheck(limits, requests, held)
  private val single               = new Array[Byte](1)
  private var first                = plain
  private var refusal: IOException = _
  private var waiting              = Array.emptyByteArray // bytes kept back, not walked yet

  override def read(): Int = if (read(single, 0, 1) < 0) -1 else single(0) & 0xff

  override def read(bytes: Array[Byte], offset: Int, length: Int): Int = {
    Objects.checkFromIndexSize(offset, length, bytes.length)
    if (refusal != null) throw new IOException(refusal.getMessage, refusal.getCause)
    if (length == 0) return 0
    var handed = 0
    // Never zero: a read that held only dropped messages reads again.
    while (handed == 0) {
      val got = take(bytes, offset, length)
      if (got < 0) return got
      if (got > 0) {
        val tlsReply = first && (bytes(offset) == 'S' || bytes(offset) == 'N')
        first = false
        handed = if (tlsReply) got else checked(bytes, offset, got)
      }
    }
    handed
  }

  private def take(bytes: Array[Byte], offset: Int, length: Int): Int =
    if (waiting.length == 0) in.read(bytes, offset, if (first) 1 else length)
    else {
      val count = math.min(length, waiting.length)
      System.arraycopy(waiting, 0, bytes, offset, count)
      waiting = Arrays.copyOfRange(waiting, count, waiting.length)
      count
    }

  private def checked(bytes: Array[Byte], offset: Int, count: Int): Int =
    try {
      val handed  = check.walk(bytes, offset, offset + count) - offset
      val stopped = check.stoppedAt
      if (stopped < offset + count) {
        val kept = Arrays.copyOfRange(bytes, stopped, offset + count)
        val all  = Arrays.copyOf(kept, kept.length + waiting.length)
        System.arraycopy(waiting, 0, all, kept.length, waiting.length)
        waiting = all
      }
      handed
    } catch {
      case e: IOException =>
        refusal = e
        throw e
    }

  override def available(): Int = waiting.length + in.available()

  override def close(): Unit = in.close()

  /** The output of the same connection, so that the requests sent on it are known. */
  def watching(target: OutputStream): OutputStream = new FilterOutputStream(target) {
    override def write(b: Int): Unit = write(Array(b.toByte), 0, 1)
    override def write(bytes: Array[Byte], offset: Int, length: Int): Unit = {
      requests.sent(bytes, offset, length)
      target.write(bytes, offset, length)
    }
  }

  /** Runs one statement of a read: its answers are held to the read's own limits. */
  def statement[T](body: => T): T = {
    requests.openStatement()
    check.newStatement()
    try body
    finally requests.closeStatement()
  }

  /** [[statement]], with what is held above `reserve` charged to `account` while it runs. `ceiling` bounds what the row being turned into
   *  text may add. A refusal for room is thrown as the busy refusal, whatever the driver made of it. */
  def charged[T](account: RowsAccount, reserve: Long, ceiling: Long)(body: => T): T =
    try {
      try {
        held.attach(account, reserve, ceiling)
        statement(body)
      } finally held.detach()
    } catch {
      case e: Exception if held.outOfRoom =>
        val busy = SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage)
        busy.initCause(e)
        throw busy
    }

  /** What is held now, as the account is charged for it. */
  private[connectors] def heldBytes: Long = held.held

  /** What the connection keeps between reads. */
  private[connectors] def lastingBytes: Long = held.lasting
}
