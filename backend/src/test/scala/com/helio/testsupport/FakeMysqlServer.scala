package com.helio.testsupport

import java.io.{ByteArrayOutputStream, DataInputStream, EOFException, IOException, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket, SocketException}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{ConcurrentHashMap, ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import javax.net.ssl.{SSLContext, SSLSocket}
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
 *  socket and joins every thread it started (bounded).
 *
 *  HEL-2126: the TLS handshake probe of HEL-1864 is a mode of this one fake ([[FakeMysqlServer.Tls]]). In [[FakeMysqlServer.HandshakeProbe]]
 *  mode the greeting carries CLIENT_SSL only when `offerSsl`; the first client packet is classified (an SSLRequest is answered with garbage or
 *  upgraded to TLS, a long one is a plaintext HandshakeResponse), the four observation flags are set, and the connection is then closed WITHOUT
 *  an OK, so a client connect fails after the handshake. Each fake's threads carry its own [[threadTag]], so a leak check can be scoped to it. */
final class FakeMysqlServer(
    bind: InetAddress,
    stallMarker: String = "SLEEP(30)",
    stallCap: FiniteDuration = 15.seconds,
    tls: FakeMysqlServer.Tls = FakeMysqlServer.Tls.Off,
    // HEL-2256, login mode (with `Tls.Off`): switch the client to `login`'s method, after upgrading to TLS with `serverTls` when given.
    login: Option[FakeMysqlLogin] = None,
    serverTls: Option[SSLContext] = None,
    // HEL-2264: a query containing `slow_answer` gets one row, this long before the result's header and again before the row.
    slowAnswer: Option[FiniteDuration] = None
) extends AutoCloseable {
  import FakeMysqlServer._

  /** Prefix of this instance's thread names: `<threadTag>-accept` and `<threadTag>-session-<n>`. */
  val threadTag: String = s"fake-mysql-${tags.incrementAndGet()}"

  /** Probe mode only: the client asked to switch to TLS (the SSLRequest packet arrived). */
  val sslRequested = new AtomicBoolean(false)

  /** Probe mode only: the server side of the TLS handshake completed. */
  val tlsCompleted = new AtomicBoolean(false)

  /** Probe mode only: a HandshakeResponse arrived over a plain socket / over TLS. */
  val plaintextResponse = new AtomicBoolean(false)
  val tlsResponse       = new AtomicBoolean(false)

  private val server  = new ServerSocket(0, 50, bind)
  val port: Int       = server.getLocalPort
  private val ids     = new AtomicInteger(0)
  private val seen    = new ConcurrentLinkedQueue[Session]()
  private val kills   = new ConcurrentLinkedQueue[Kill]()
  private val queries = new ConcurrentLinkedQueue[(Int, String)]()
  private val latches = new ConcurrentHashMap[Int, CountDownLatch]()
  private val sockets = ConcurrentHashMap.newKeySet[Socket]()
  private val threads = ConcurrentHashMap.newKeySet[Thread]()
  private val ended   = new AtomicInteger(0)

  /** Bounded wait until `n` sessions have ended (the client closed, or the fake did). */
  def awaitEnded(n: Int, within: FiniteDuration): Boolean = {
    val end = System.nanoTime() + within.toNanos
    while (ended.get < n && System.nanoTime() < end) Thread.sleep(10)
    ended.get >= n
  }

  private val acceptor = new Thread(() => acceptLoop(), s"$threadTag-accept")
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
      val t = new Thread(() => serve(sock, id), s"$threadTag-session-$id")
      t.setDaemon(true)
      threads.add(t)
      t.start()
    } catch { case _: SocketException => () }

  private def serve(sock: Socket, id: Int): Unit =
    try {
      val in  = new DataInputStream(sock.getInputStream)
      val out = sock.getOutputStream
      latches.put(id, new CountDownLatch(1))
      tls match {
        case Tls.Off if login.isDefined => sock.setSoTimeout(30000); write(out, 0, greeting(id, serverTls.isDefined)); loginSession(sock, id, in, out, login.get)
        case Tls.Off => sock.setSoTimeout(30000); write(out, 0, greeting(id, offerSsl = false)); commandLoop(sock, id, in, out)
        case probe: HandshakeProbe => sock.setSoTimeout(10000); write(out, 0, greeting(id, probe.offerSsl)); handshakeProbe(sock, in, out, probe)
      }
    } catch { case _: IOException => () }
    finally { try sock.close() catch { case _: IOException => () }; ended.incrementAndGet(); () }

  /** Login mode: the (optionally TLS) HandshakeResponse, the switched login, then the command loop with packet numbers as the client's. */
  private def loginSession(sock: Socket, id: Int, plainIn: DataInputStream, plainOut: OutputStream, method: FakeMysqlLogin): Unit = {
    var in  = plainIn
    var out = plainOut
    var seq = readNumbered(in)._1
    serverTls.foreach { context =>
      val ssl = context.getSocketFactory.createSocket(sock, null, sock.getPort, false).asInstanceOf[SSLSocket]
      ssl.setUseClientMode(false)
      ssl.startHandshake()
      tlsCompleted.set(true)
      in = new DataInputStream(ssl.getInputStream)
      out = ssl.getOutputStream
      seq = readNumbered(in)._1
    }
    val read  = () => { val (n, packet) = readNumbered(in); seq = n; packet }
    val reply = (payload: Array[Byte]) => { seq += 1; write(out, seq, payload) }
    if (method.exchange(read, reply)) { reply(ok); serveCommands(sock, id, in, out) }
  }

  /** Probe mode: classify the first client packet, set the flags, then end the connection (no OK). */
  private def handshakeProbe(sock: Socket, in: DataInputStream, out: OutputStream, probe: HandshakeProbe): Unit = {
    val packet = readPacket(in)
    if (probe.offerSsl && packet.length == 32 && probe.context.isDefined) {
      sslRequested.set(true)
      if (probe.breakTls) { out.write(Array.fill[Byte](32)(0x41)); out.flush() }
      else {
        val ssl = probe.context.get.getSocketFactory.createSocket(sock, null, sock.getPort, false).asInstanceOf[SSLSocket]
        ssl.setUseClientMode(false)
        ssl.startHandshake()
        tlsCompleted.set(true)
        readPacket(new DataInputStream(ssl.getInputStream))
        tlsResponse.set(true)
      }
    } else if (packet.length > 32) plaintextResponse.set(true)
  }

  /** Off mode: OK to the HandshakeResponse, then the command loop. */
  private def commandLoop(sock: Socket, id: Int, in: DataInputStream, out: OutputStream): Unit = {
    readPacket(in)
    write(out, 2, ok)
    serveCommands(sock, id, in, out)
  }

  private def serveCommands(sock: Socket, id: Int, in: DataInputStream, out: OutputStream): Unit = {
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
  }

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
    } else if (slowAnswer.isDefined && sql.contains("slow_answer")) {
      val pause = () => Thread.sleep(slowAnswer.get.toMillis)
      pause()
      resultSet(out, List("1"), _ => "1", pause)
    } else if (login.isDefined && (sql.endsWith("SELECT 1") || sql.endsWith("@@SESSION.transaction_read_only"))) {
      // The query of a login test, and the read-only flag `SqlReadOnlyTxn` reads back: one column, the value 1.
      resultSet(out, List("1"), _ => "1")
    } else {
      val aliases = AliasPattern.findAllMatchIn(sql).map(_.group(1)).toList
      if (sql.contains("@@") && aliases.nonEmpty) resultSet(out, aliases, ServerVariables.getOrElse(_, "")) else write(out, 1, ok)
    }
  }

  /** One text-protocol row of canned values, one VAR_STRING column per alias (no DEPRECATE_EOF, so EOF packets frame it). */
  private def resultSet(out: OutputStream, aliases: List[String], value: String => String, beforeRow: () => Unit = () => ()): Unit = {
    write(out, 1, Array(aliases.size.toByte))
    aliases.zipWithIndex.foreach { case (a, i) => write(out, 2 + i, columnDefinition(a)) }
    var seq = 2 + aliases.size
    write(out, seq, eof); seq += 1
    val row = new ByteArrayOutputStream()
    aliases.foreach(a => lenenc(row, value(a).getBytes(UTF_8)))
    beforeRow()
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

  /** Per-instance thread-name tags (`fake-mysql-1`, `-2`, ...). */
  private val tags = new AtomicInteger(0)

  /** How the fake answers the greeting: `Off` is the multi-session command loop; [[HandshakeProbe]] is the TLS handshake probe. */
  sealed trait Tls
  object Tls { case object Off extends Tls }

  /** Probe mode: CLIENT_SSL is offered iff `offerSsl`; with a `context` an SSLRequest is upgraded to TLS (or answered with garbage when `breakTls`). */
  final case class HandshakeProbe(context: Option[SSLContext], offerSsl: Boolean, breakTls: Boolean = false) extends Tls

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

  /** Protocol 10 greeting: PROTOCOL_41, SECURE_CONNECTION, PLUGIN_AUTH and the rest Connector/J requires, CLIENT_SSL only when `offerSsl`, `mysql_native_password`. */
  private[testsupport] def greeting(id: Int, offerSsl: Boolean): Array[Byte] = {
    val caps = 0x1 | 0x4 | 0x8 | 0x200 | (if (offerSsl) 0x800 else 0) | 0x2000 | 0x8000 | (1 << 19) | (1 << 21)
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

  private def readPacket(in: DataInputStream): Array[Byte] = readNumbered(in)._2

  private def readNumbered(in: DataInputStream): (Int, Array[Byte]) = {
    val header = new Array[Byte](4)
    in.readFully(header)
    val len = (header(0) & 0xff) | ((header(1) & 0xff) << 8) | ((header(2) & 0xff) << 16)
    if (len == 0) throw new EOFException("empty packet")
    val buf = new Array[Byte](len)
    in.readFully(buf)
    (header(3) & 0xff, buf)
  }
}
