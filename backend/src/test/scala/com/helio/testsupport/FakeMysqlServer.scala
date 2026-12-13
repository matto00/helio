package com.helio.testsupport

import java.io.{ByteArrayOutputStream, DataInputStream, EOFException, IOException, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket, SocketException}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{ConcurrentHashMap, ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import scala.jdk.CollectionConverters._

/** HEL-2101: a test-only MySQL front door that serves SEVERAL concurrent sessions, so a real Connector/J query timeout can run end to end.
 *  Each connection gets a protocol-10 greeting carrying its own connection id (1, 2, ...), a no-password-check OK to the HandshakeResponse
 *  (no TLS), and a text-protocol answer per `COM_QUERY`:
 *  - a query containing `stallMarker` blocks that connection until a `KILL QUERY <its id>` arrives (answered with ERR 1317, as a real server
 *    does) or `stallCap` passes (answered with ERR 1205, never a close, so a red run ends deterministically and names the cause);
 *  - `KILL QUERY <n>` is recorded with the address it arrived on, releases connection `n`, and is answered OK;
 *  - a `SELECT @@... AS name` (Connector/J's connect-time variable fetch) gets one row with a canned value per alias;
 *  - anything else (`SET ...`) gets OK; an unknown command byte gets an ERR, so a surprise fails loudly instead of hanging.
 *  Every accepted connection is recorded with its LOCAL address (the proof of which validated address it reached). [[close]] closes every
 *  socket and joins every thread it started (bounded). */
final class FakeMysqlServer(bind: InetAddress, stallMarker: String = "SLEEP(30)", stallCap: FiniteDuration = 15.seconds) extends AutoCloseable {
  import FakeMysqlServer._

  private val server  = new ServerSocket(0, 50, bind)
  val port: Int       = server.getLocalPort
  private val ids     = new AtomicInteger(0)
  private val seen    = new ConcurrentLinkedQueue[Session]()
  private val kills   = new ConcurrentLinkedQueue[Kill]()
  private val queries = new ConcurrentLinkedQueue[(Int, String)]()
  private val latches = new ConcurrentHashMap[Int, CountDownLatch]()
  private val sockets = ConcurrentHashMap.newKeySet[Socket]()
  private val threads = ConcurrentHashMap.newKeySet[Thread]()

  private val acceptor = new Thread(() => acceptLoop(), "fake-mysql-accept")
  acceptor.setDaemon(true)
  acceptor.start()

  /** Every connection accepted so far, in accept order. */
  def sessions: List[Session] = seen.asScala.toList

  /** Every `KILL QUERY` received. */
  def killsReceived: List[Kill] = kills.asScala.toList

  /** Every `COM_QUERY` text received, with the connection id it arrived on (the packet-probe hook: print it to see what a driver sends; no assertion reads it). */
  def queriesReceived: List[(Int, String)] = queries.asScala.toList

  /** Bounded state wait until `n` connections were accepted and `m` kills received. */
  def await(n: Int, m: Int, within: FiniteDuration = 5.seconds): Boolean = {
    val end = System.nanoTime() + within.toNanos
    while ((seen.size < n || kills.size < m) && System.nanoTime() < end) Thread.sleep(10)
    seen.size >= n && kills.size >= m
  }

  private def acceptLoop(): Unit =
    try while (!server.isClosed) {
      val sock = server.accept()
      val id   = ids.incrementAndGet()
      seen.add(Session(id, sock.getLocalAddress))
      sockets.add(sock)
      val t = new Thread(() => serve(sock, id), s"fake-mysql-session-$id")
      t.setDaemon(true)
      threads.add(t)
      t.start()
    } catch { case _: SocketException => () }

  private def serve(sock: Socket, id: Int): Unit =
    try {
      sock.setSoTimeout(30000)
      val in  = new DataInputStream(sock.getInputStream)
      val out = sock.getOutputStream
      latches.put(id, new CountDownLatch(1))
      write(out, 0, greeting(id))
      readPacket(in)
      write(out, 2, ok)
      var open = true
      while (open) {
        val p = readPacket(in)
        p(0) match {
          case 0x01 => open = false
          case 0x03 => query(new String(p, 1, p.length - 1, UTF_8), id, sock, out)
          case 0x0e => write(out, 1, ok)
          case c    => write(out, 1, err(1047, "08S01", s"fake server: unexpected command $c"))
        }
      }
    } catch { case _: IOException => () }
    finally try sock.close() catch { case _: IOException => () }

  private def query(sql: String, id: Int, sock: Socket, out: OutputStream): Unit = {
    queries.add(id -> sql)
    val kill = KillPattern.findFirstMatchIn(sql)
    if (sql.contains(stallMarker)) {
      if (latches.get(id).await(stallCap.toMillis, TimeUnit.MILLISECONDS)) write(out, 1, err(1317, "70100", "Query execution was interrupted"))
      else write(out, 1, err(1205, "HY000", "fake server: stall cap expired, no KILL QUERY arrived"))
    } else if (kill.isDefined) {
      val target = kill.get.group(1).toInt
      kills.add(Kill(id, sock.getLocalAddress, target))
      Option(latches.get(target)).foreach(_.countDown())
      write(out, 1, ok)
    } else {
      val aliases = AliasPattern.findAllMatchIn(sql).map(_.group(1)).toList
      if (sql.contains("@@") && aliases.nonEmpty) resultSet(out, aliases) else write(out, 1, ok)
    }
  }

  /** One text-protocol row of canned values, one VAR_STRING column per alias (no DEPRECATE_EOF, so EOF packets frame it). */
  private def resultSet(out: OutputStream, aliases: List[String]): Unit = {
    write(out, 1, Array(aliases.size.toByte))
    aliases.zipWithIndex.foreach { case (a, i) => write(out, 2 + i, columnDefinition(a)) }
    var seq = 2 + aliases.size
    write(out, seq, eof); seq += 1
    val row = new ByteArrayOutputStream()
    aliases.foreach(a => lenenc(row, ServerVariables.getOrElse(a, "").getBytes(UTF_8)))
    write(out, seq, row.toByteArray); seq += 1
    write(out, seq, eof)
  }

  override def close(): Unit = {
    server.close()
    latches.values().forEach(_.countDown()) // releases a session stalled at close time at once
    sockets.forEach(s => try s.close() catch { case _: IOException => () })
    threads.forEach(_.join(2000))
    acceptor.join(2000)
  }
}

object FakeMysqlServer {
  /** One accepted connection: its server-assigned id and the local address it arrived on. */
  final case class Session(id: Int, local: InetAddress)

  /** A `KILL QUERY` received on connection `byConnection` (arrived on `local`), aimed at connection `target`. */
  final case class Kill(byConnection: Int, local: InetAddress, target: Int)

  private val KillPattern  = """(?i)KILL\s+QUERY\s+(\d+)""".r
  private val AliasPattern = """(?i)\sAS\s+(\w+)""".r

  private val ServerVariables = Map(
    "auto_increment_increment" -> "1", "character_set_client" -> "utf8mb4", "character_set_connection" -> "utf8mb4",
    "character_set_results" -> "utf8mb4", "character_set_server" -> "utf8mb4", "collation_server" -> "utf8mb4_0900_ai_ci",
    "collation_connection" -> "utf8mb4_0900_ai_ci", "interactive_timeout" -> "28800", "license" -> "GPL", "lower_case_table_names" -> "0",
    "max_allowed_packet" -> "67108864", "net_write_timeout" -> "60", "performance_schema" -> "1", "system_time_zone" -> "UTC",
    "time_zone" -> "UTC", "transaction_isolation" -> "REPEATABLE-READ", "wait_timeout" -> "28800"
  )

  private val ok  = Array[Byte](0, 0, 0, 2, 0, 0, 0)
  private val eof = Array[Byte](0xfe.toByte, 0, 0, 2, 0)

  private def err(code: Int, state: String, msg: String): Array[Byte] =
    Array[Byte](0xff.toByte, (code & 0xff).toByte, (code >> 8).toByte, '#'.toByte) ++ state.getBytes(UTF_8) ++ msg.getBytes(UTF_8)

  private def lenenc(b: ByteArrayOutputStream, bytes: Array[Byte]): Unit = { b.write(bytes.length); b.write(bytes) }

  private def columnDefinition(name: String): Array[Byte] = {
    val b = new ByteArrayOutputStream()
    List("def", "", "", "", name, name).foreach(s => lenenc(b, s.getBytes(UTF_8)))
    b.write(0x0c); b.write(Array[Byte](45, 0)); b.write(Array[Byte](0, 1, 0, 0)); b.write(0xfd); b.write(Array[Byte](0, 0)); b.write(0); b.write(Array[Byte](0, 0))
    b.toByteArray
  }

  /** Protocol 10 greeting: PROTOCOL_41, SECURE_CONNECTION, PLUGIN_AUTH and the rest Connector/J requires, no CLIENT_SSL, `mysql_native_password`. */
  private def greeting(id: Int): Array[Byte] = {
    val caps = 0x1 | 0x4 | 0x8 | 0x200 | 0x2000 | 0x8000 | (1 << 19) | (1 << 21)
    val b    = new ByteArrayOutputStream()
    b.write(0x0a)
    b.write("8.0.33-fake".getBytes(UTF_8)); b.write(0)
    b.write(Array[Byte](id.toByte, (id >> 8).toByte, 0, 0))
    b.write("abcdefgh".getBytes(UTF_8)); b.write(0)
    b.write(Array[Byte]((caps & 0xff).toByte, ((caps >> 8) & 0xff).toByte))
    b.write(45)
    b.write(Array[Byte](2, 0))
    b.write(Array[Byte](((caps >> 16) & 0xff).toByte, ((caps >> 24) & 0xff).toByte))
    b.write(21)
    b.write(new Array[Byte](10))
    b.write("ijklmnopqrst".getBytes(UTF_8)); b.write(0)
    b.write("mysql_native_password".getBytes(UTF_8)); b.write(0)
    b.toByteArray
  }

  private def write(out: OutputStream, seq: Int, payload: Array[Byte]): Unit = synchronized {
    out.write(Array[Byte]((payload.length & 0xff).toByte, ((payload.length >> 8) & 0xff).toByte, ((payload.length >> 16) & 0xff).toByte, seq.toByte))
    out.write(payload); out.flush()
  }

  private def readPacket(in: DataInputStream): Array[Byte] = {
    val header = new Array[Byte](4)
    in.readFully(header)
    val len = (header(0) & 0xff) | ((header(1) & 0xff) << 8) | ((header(2) & 0xff) << 16)
    if (len == 0) throw new EOFException("empty packet")
    val buf = new Array[Byte](len)
    in.readFully(buf)
    buf
  }
}
