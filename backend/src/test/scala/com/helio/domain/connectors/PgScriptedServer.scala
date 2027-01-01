package com.helio.domain.connectors

import java.io.{BufferedInputStream, DataInputStream, OutputStream}
import java.net.{InetAddress, ServerSocket, Socket}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.{SSLContext, SSLSocket}
import scala.jdk.CollectionConverters._

/** HEL-2346: the answer to one SELECT: the row description, then what follows Execute (rows and the command result).
 *  `hangUp` closes the connection after them. `later`, if given, answers each further Execute of the statement. */
final case class PgScriptedAnswer(description: Array[Byte], rows: Array[Byte], hangUp: Boolean = false, later: Option[Array[Byte]] = None)

/** HEL-2346: what one connection of a [[PgScriptedServer]] says.
 *  `login` is sent before the login's ready-for-query; `atEnd` before the answer to a ROLLBACK; `simple` answers a SELECT sent as a
 *  simple query. */
final case class PgScript(
    answer: PgScriptedAnswer,
    login: Array[Byte] = Array.emptyByteArray,
    atEnd: Array[Byte] = Array.emptyByteArray,
    simple: Array[Byte] = Array.emptyByteArray,
    // Called once a further Execute's rows are sent; what it returns is sent after them.
    afterLater: () => Array[Byte] = () => Array.emptyByteArray
)

/** HEL-2346: a scripted PostgreSQL server on 127.0.0.1, port 0: trust login, the simple and extended protocols, optional TLS.
 *  `scripts(n)` serves the n-th connection; the last one serves every later connection. */
final class PgScriptedServer(scripts: Seq[PgScript], tls: Option[SSLContext] = None) extends AutoCloseable {

  def this(script: PgScript) = this(Seq(script), None)

  private val server  = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  private val sockets = new ConcurrentLinkedQueue[Socket]()
  private val logins  = new AtomicInteger()

  val port: Int = server.getLocalPort

  private val acceptor = daemon("pg-scripted-accept") {
    while (!server.isClosed) {
      val s = server.accept()
      sockets.add(s)
      daemon("pg-scripted-serve")(try serve(s) finally s.close())
    }
  }

  private def daemon(name: String)(body: => Unit): Thread = {
    val t = new Thread(() => try body catch { case _: Exception => () }, name)
    t.setDaemon(true)
    t.start()
    t
  }

  private def serve(raw: Socket): Unit = {
    raw.setSoTimeout(20000)
    raw.setTcpNoDelay(true)
    var in                = new DataInputStream(new BufferedInputStream(raw.getInputStream))
    var out: OutputStream = raw.getOutputStream
    var length            = in.readInt()
    var code              = in.readInt()
    if (length == 8 && code == 80877103) {
      tls match {
        case Some(ctx) =>
          out.write('S')
          out.flush()
          val ssl = ctx.getSocketFactory.createSocket(raw, null, raw.getPort, false).asInstanceOf[SSLSocket]
          ssl.setUseClientMode(false)
          ssl.startHandshake()
          in = new DataInputStream(new BufferedInputStream(ssl.getInputStream))
          out = ssl.getOutputStream
        case None =>
          out.write('N')
          out.flush()
      }
      length = in.readInt()
      code = in.readInt()
    }
    if (code != 80877102) {
      in.readNBytes(length - 8)
      val script = scripts(math.min(logins.getAndIncrement(), scripts.size - 1))
      send(out, PgWire.concat(PgWire.AuthenticationOk, PgWire.LoginSettings, PgWire.BackendKey, script.login, PgWire.ready()))
      requests(in, out, script)
    }
  }

  private def requests(in: DataInputStream, out: OutputStream, script: PgScript): Unit = {
    var statement = ""
    var prepared  = Map.empty[String, String]
    var status    = 'I'
    var open      = true
    var bound     = false // a Bind since the last Execute
    def isSelect  = statement.trim.regionMatches(true, 0, "SELECT", 0, 6)
    def completed(sql: String): Array[Byte] = {
      val tag = sql.trim.takeWhile(c => c.isLetter).toUpperCase
      if (tag == "BEGIN") status = 'T'
      if (tag == "ROLLBACK" || tag == "COMMIT") status = 'I'
      PgWire.command(tag)
    }
    while (open) {
      val kind = in.read()
      if (kind < 0) open = false
      else {
        val body = in.readNBytes(in.readInt() - 4)
        kind.toChar match {
          case 'Q' =>
            val sql    = new String(body, UTF_8).takeWhile(_ != 0)
            val before = if (sql.startsWith("ROLLBACK")) script.atEnd else Array.emptyByteArray
            val done   = if (sql.startsWith("SELECT")) script.simple else completed(sql)
            send(out, PgWire.concat(before, done, PgWire.ready(status)))
          case 'P' =>
            val Array(name, sql) = new String(body, UTF_8).split("\u0000", 3).take(2)
            prepared = prepared.updated(name, sql)
            statement = sql
            send(out, PgWire.ParseComplete)
          case 'B' =>
            statement = prepared.getOrElse(new String(body, UTF_8).split("\u0000", 3)(1), "")
            bound = true
            send(out, PgWire.BindComplete)
          case 'D' =>
            if (body.headOption.contains('S'.toByte)) send(out, PgWire.NoParameters)
            send(out, if (isSelect) script.answer.description else PgWire.NoData)
          case 'E' =>
            if (isSelect) {
              script.answer.later.filter(_ => !bound) match {
                case Some(more) =>
                  send(out, more)
                  send(out, script.afterLater())
                case None => send(out, script.answer.rows)
              }
              bound = false
              open = !script.answer.hangUp
            } else {
              if (statement.startsWith("ROLLBACK")) send(out, script.atEnd)
              send(out, completed(statement))
            }
          case 'C' => send(out, PgWire.CloseComplete)
          case 'S' => send(out, PgWire.ready(status))
          case 'X' => open = false
          case _   => ()
        }
      }
    }
  }

  private def send(out: OutputStream, bytes: Array[Byte]): Unit = {
    out.write(bytes)
    out.flush()
  }

  override def close(): Unit = {
    server.close()
    sockets.asScala.foreach(_.close())
    acceptor.join(2000)
  }
}
