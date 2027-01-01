package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import java.io.{IOException, InputStream, OutputStream}
import java.net.{InetAddress, Socket, SocketAddress, SocketOption}
import java.nio.channels.SocketChannel
import java.sql.Connection
import java.util.function.BiFunction
import java.util.{List => JList, Set => JSet}
import javax.net.ssl.{HandshakeCompletedListener, SSLParameters, SSLSession, SSLSocket}

/** HEL-2346: the PostgreSQL driver's socket: an [[EgressValidatingSocket]] whose input is checked until TLS takes the socket over. */
final class PgCheckedSocket(predicate: Option[InetAddress => Boolean], private[connectors] val limits: PgAnswerLimits)
    extends EgressValidatingSocket(predicate) {

  private var underTls                 = false
  private var overTls: PgAnswerStream  = _
  private lazy val own: PgAnswerStream = new PgAnswerStream(super.getInputStream(), limits, plain = true)
  private lazy val ownOut: OutputStream = own.watching(super.getOutputStream())

  /** From here the TLS layer reads the socket itself, and the check is on what it decrypts. */
  private[connectors] def handToTls(): Unit = underTls = true

  private[connectors] def secured(stream: PgAnswerStream): Unit = overTls = stream

  /** The check the driver reads through now. */
  private[connectors] def answers: PgAnswerStream = if (overTls != null) overTls else own

  override def getInputStream: InputStream = if (underTls) super.getInputStream() else own

  override def getOutputStream: OutputStream = if (underTls) super.getOutputStream() else ownOut
}

/** HEL-2346: one statement of a read on a connection's checked stream. A connection without one (MySQL, a test's stand-in) runs `body` as it is. */
private[connectors] object PgAnswerStatement {

  private def stream(conn: Connection): Option[PgAnswerStream] = SqlOpenConnection.sockets(conn).flatMap(_.checkedSocket).map(_.answers)

  /** A PostgreSQL read's reserve is held before its connection opens; no room is [[SqlRowsBusyException]]. */
  def holdReserve(account: RowsAccount, caps: SqlReadCaps, dialect: String): Unit =
    if (dialect == "postgresql" && account != null && !account.raiseTo(caps.driverReserve(dialect)))
      throw SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage)

  /** Runs `body`, which runs one statement and closes it and its result, under the read's limits. With an `account`, what the driver
   *  holds above the read's reserve is charged to it meanwhile, and no room is thrown as [[SqlRowsBusyException]]. */
  def around[T](conn: Connection, account: RowsAccount, caps: SqlReadCaps)(body: => T): T =
    stream(conn) match {
      case None => body
      case Some(answers) if account == null => answers.statement(body)
      case Some(answers) =>
        val reserve = caps.driverReserve("postgresql")
        val ceiling = answers.limits.heldCeilingBytes.getOrElse(math.max(0L, account.poolCapacity - (caps.budgetBytes - reserve)))
        answers.charged(account, reserve, ceiling)(body)
    }

  /** True when `conn` keeps more than a pooled connection may. */
  def keepsTooMuch(conn: Connection): Boolean = stream(conn).exists(answers => answers.lastingBytes > answers.limits.keptBetweenBytes)
}

private[connectors] object PgCheckedSslSocket {

  /** Wraps the TLS socket `make` builds over `socket`. Any socket that is not checked is refused. */
  def around(socket: Socket)(make: => Socket): Socket = socket match {
    case checked: PgCheckedSocket =>
      checked.handToTls()
      make match {
        case ssl: SSLSocket =>
          val wrapped = new PgCheckedSslSocket(ssl, checked.limits)
          checked.secured(wrapped.answers)
          wrapped
        case _ => throw new IOException("TLS gave no TLS socket")
      }
    case _ => throw new IOException("TLS over a socket that is not checked is refused")
  }
}

/** HEL-2346: the TLS socket, every public method passed on to `tls`, with the check on its decrypted input. It changes nothing of the
 *  handshake: the trust, host name and session stay those of `tls`. */
private[connectors] final class PgCheckedSslSocket(tls: SSLSocket, limits: PgAnswerLimits) extends SSLSocket {

  private[connectors] lazy val answers: PgAnswerStream = new PgAnswerStream(tls.getInputStream, limits, plain = false)
  private lazy val out: OutputStream                   = answers.watching(tls.getOutputStream)

  override def getInputStream: InputStream   = answers
  override def getOutputStream: OutputStream = out

  override def connect(endpoint: SocketAddress): Unit               = tls.connect(endpoint)
  override def connect(endpoint: SocketAddress, timeout: Int): Unit = tls.connect(endpoint, timeout)
  override def bind(bindpoint: SocketAddress): Unit                 = tls.bind(bindpoint)
  override def getInetAddress: InetAddress                          = tls.getInetAddress
  override def getLocalAddress: InetAddress                         = tls.getLocalAddress
  override def getPort: Int                                         = tls.getPort
  override def getLocalPort: Int                                    = tls.getLocalPort
  override def getRemoteSocketAddress: SocketAddress                = tls.getRemoteSocketAddress
  override def getLocalSocketAddress: SocketAddress                 = tls.getLocalSocketAddress
  override def getChannel: SocketChannel                            = tls.getChannel
  override def setTcpNoDelay(on: Boolean): Unit                     = tls.setTcpNoDelay(on)
  override def getTcpNoDelay: Boolean                               = tls.getTcpNoDelay
  override def setSoLinger(on: Boolean, linger: Int): Unit          = tls.setSoLinger(on, linger)
  override def getSoLinger: Int                                     = tls.getSoLinger
  override def sendUrgentData(data: Int): Unit                      = tls.sendUrgentData(data)
  override def setOOBInline(on: Boolean): Unit                      = tls.setOOBInline(on)
  override def getOOBInline: Boolean                                = tls.getOOBInline
  override def setSoTimeout(timeout: Int): Unit                     = tls.setSoTimeout(timeout)
  override def getSoTimeout: Int                                    = tls.getSoTimeout
  override def setSendBufferSize(size: Int): Unit                   = tls.setSendBufferSize(size)
  override def getSendBufferSize: Int                               = tls.getSendBufferSize
  override def setReceiveBufferSize(size: Int): Unit                = tls.setReceiveBufferSize(size)
  override def getReceiveBufferSize: Int                            = tls.getReceiveBufferSize
  override def setKeepAlive(on: Boolean): Unit                      = tls.setKeepAlive(on)
  override def getKeepAlive: Boolean                                = tls.getKeepAlive
  override def setTrafficClass(tc: Int): Unit                       = tls.setTrafficClass(tc)
  override def getTrafficClass: Int                                 = tls.getTrafficClass
  override def setReuseAddress(on: Boolean): Unit                   = tls.setReuseAddress(on)
  override def getReuseAddress: Boolean                             = tls.getReuseAddress
  override def close(): Unit                                        = tls.close()
  override def shutdownInput(): Unit                                = tls.shutdownInput()
  override def shutdownOutput(): Unit                               = tls.shutdownOutput()
  override def toString: String                                     = tls.toString
  override def isConnected: Boolean                                 = tls.isConnected
  override def isBound: Boolean                                     = tls.isBound
  override def isClosed: Boolean                                    = tls.isClosed
  override def isInputShutdown: Boolean                             = tls.isInputShutdown
  override def isOutputShutdown: Boolean                            = tls.isOutputShutdown
  override def setPerformancePreferences(connectionTime: Int, latency: Int, bandwidth: Int): Unit =
    tls.setPerformancePreferences(connectionTime, latency, bandwidth)
  override def setOption[T](name: SocketOption[T], value: T): Socket = { tls.setOption(name, value); this }
  override def getOption[T](name: SocketOption[T]): T                = tls.getOption(name)
  override def supportedOptions(): JSet[SocketOption[_]]             = tls.supportedOptions()

  override def getSupportedCipherSuites: Array[String]              = tls.getSupportedCipherSuites
  override def getEnabledCipherSuites: Array[String]                = tls.getEnabledCipherSuites
  override def setEnabledCipherSuites(suites: Array[String]): Unit  = tls.setEnabledCipherSuites(suites)
  override def getSupportedProtocols: Array[String]                 = tls.getSupportedProtocols
  override def getEnabledProtocols: Array[String]                   = tls.getEnabledProtocols
  override def setEnabledProtocols(protocols: Array[String]): Unit  = tls.setEnabledProtocols(protocols)
  override def getSession: SSLSession                               = tls.getSession
  override def getHandshakeSession: SSLSession                      = tls.getHandshakeSession
  override def addHandshakeCompletedListener(listener: HandshakeCompletedListener): Unit    = tls.addHandshakeCompletedListener(listener)
  override def removeHandshakeCompletedListener(listener: HandshakeCompletedListener): Unit = tls.removeHandshakeCompletedListener(listener)
  override def startHandshake(): Unit                               = tls.startHandshake()
  override def setUseClientMode(mode: Boolean): Unit                = tls.setUseClientMode(mode)
  override def getUseClientMode: Boolean                            = tls.getUseClientMode
  override def setNeedClientAuth(need: Boolean): Unit               = tls.setNeedClientAuth(need)
  override def getNeedClientAuth: Boolean                           = tls.getNeedClientAuth
  override def setWantClientAuth(want: Boolean): Unit               = tls.setWantClientAuth(want)
  override def getWantClientAuth: Boolean                           = tls.getWantClientAuth
  override def setEnableSessionCreation(flag: Boolean): Unit        = tls.setEnableSessionCreation(flag)
  override def getEnableSessionCreation: Boolean                    = tls.getEnableSessionCreation
  override def getSSLParameters: SSLParameters                      = tls.getSSLParameters
  override def setSSLParameters(params: SSLParameters): Unit        = tls.setSSLParameters(params)
  override def getApplicationProtocol: String                       = tls.getApplicationProtocol
  override def getHandshakeApplicationProtocol: String              = tls.getHandshakeApplicationProtocol
  override def setHandshakeApplicationProtocolSelector(selector: BiFunction[SSLSocket, JList[String], String]): Unit =
    tls.setHandshakeApplicationProtocolSelector(selector)
  override def getHandshakeApplicationProtocolSelector: BiFunction[SSLSocket, JList[String], String] =
    tls.getHandshakeApplicationProtocolSelector
}
