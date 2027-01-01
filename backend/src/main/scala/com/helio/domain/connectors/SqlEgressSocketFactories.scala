package com.helio.domain.connectors

import com.helio.services.sources.ContentSourceSupport
import com.mysql.cj.conf.{PropertyKey, PropertySet}
import com.mysql.cj.protocol.StandardSocketFactory
import org.postgresql.PGProperty

import java.io.{Closeable, IOException}
import java.net.{InetAddress, InetSocketAddress, Socket, SocketAddress, SocketException}
import java.util.{Collections, Properties, WeakHashMap}
import javax.net.SocketFactory
import scala.concurrent.duration.FiniteDuration

/** Thrown by [[EgressValidatingSocket]] (and the pinned factories) before any TCP connect. Deliberately an `IOException` but
 *  NOT a `SocketException`: mysql-connector-j's address loop swallows `SocketException` and tries
 *  the next resolved record, which would turn a refusal into a silent retry. The typed
 *  [[SqlEgressRefusedException]] rides as the cause so `SqlConnectorDriver.connect` can unwrap it
 *  from the driver's own wrapper (PSQLException / CommunicationsException). */
final class EgressConnectRefusedException(msg: String)
    extends IOException(msg, SqlEgressRefusedException(msg))

/** HEL-2256: the sockets made for one `connect`, so that a failed connect of any kind, and one whose deadline passes, closes them.
 *  Once the connect has ended the holder ignores later sockets and a late `expire`, so the connect's deadline never touches an open
 *  connection. After a success it keeps the sockets for [[endOpen]] only (HEL-2264), and `stepLimit` is the limit of each step on that
 *  connection and of each cancel connection opened for it. No egress decision reads it. */
final class ConnectSockets(val stepLimit: FiniteDuration = SqlOpenConnection.DefaultLimit) {
  private var held    = List.empty[Socket]
  private var ended   = false
  private var expired = false
  // HEL-2264: set by a successful connect.
  private var succeeded                              = false
  private var kept                                   = List.empty[Socket]
  private var cancelBy: Option[SqlConnectDeadline] = None

  /** The deadline of the latest cancel connection of this connection, for a login step of it. */
  private[connectors] def cancelDeadline: Option[SqlConnectDeadline] = synchronized(cancelBy)

  /** Where a socket factory holds the sockets of the connection it is making now: this holder while the connect is running or has
   *  failed; after a success the socket is a cancel connection's, which gets a holder of its own that expires at `stepLimit`. */
  private[connectors] def opening(): ConnectSockets = {
    val cancel = synchronized {
      Option.when(succeeded) {
        val deadline = SqlConnectDeadline(stepLimit)
        cancelBy = Some(deadline)
        deadline
      }
    }
    cancel.fold(this) { deadline =>
      val sockets = new ConnectSockets(stepLimit)
      deadline.expire(sockets)
      sockets
    }
  }

  /** HEL-2346: the checked socket of a connection that is open (PostgreSQL only). */
  private[connectors] def checkedSocket: Option[PgCheckedSocket] = synchronized(kept.collectFirst { case s: PgCheckedSocket if !s.isClosed => s })

  /** Closes the sockets of a connection that is open. */
  private[connectors] def endOpen(): Unit = {
    val made = synchronized { val sockets = kept; kept = Nil; sockets }
    made.foreach(close)
  }

  /** Under one lock a socket is either held before the expiry, and closed by it, or refused after it. The refusal is an `IOException`
   *  that is not a `SocketException`: Connector/J's address loop swallows those and would try the next address. */
  private[connectors] def hold(socket: Socket): Unit = {
    val refused = synchronized {
      if (!ended && !expired) held ::= socket
      expired
    }
    if (refused) {
      close(socket)
      throw new IOException(ConnectSockets.ExpiredMessage)
    }
  }

  /** The deadline of a connect that has not ended: closes every socket held, which makes the driver return. */
  private[connectors] def expire(): Unit = {
    val made = synchronized {
      if (ended) Nil
      else { expired = true; take() }
    }
    made.foreach(close)
  }

  /** A connection that arrives after [[expire]] is handed to `discard` and the connect fails. */
  private[connectors] def closingOnFailure[T](connect: => T)(discard: T => Unit): T = {
    var connected = false
    try {
      val result = connect
      connected = synchronized { ended = true; !expired }
      if (!connected) {
        discard(result)
        throw new IOException(ConnectSockets.ExpiredMessage)
      }
      result
    } finally {
      val failed = synchronized {
        ended = true
        val made = take()
        if (connected) { succeeded = true; kept = made; Nil }
        else made
      }
      failed.foreach(close)
    }
  }

  private def take(): List[Socket] = { val sockets = held; held = Nil; sockets }

  private def close(socket: Socket): Unit =
    try socket.close()
    catch { case _: IOException => () }
}

private object ConnectSockets {
  val ExpiredMessage = "SQL connection deadline passed"
}

/** HEL-2088: where one `SqlConnectorDriver.connect` is allowed to connect. `validated` is every address the injected resolver
 *  returned for the configured host in the gate's single resolution, each admitted by the egress policy, in the resolver's order;
 *  `predicate` is the connect-time check each pinned socket re-applies; `configuredHost` is for diagnostics only and no decision
 *  reads it. */
final case class ConnectTarget(
    validated: Vector[InetAddress],
    port: Int,
    predicate: InetAddress => Boolean,
    configuredHost: String,
    sockets: ConnectSockets = new ConnectSockets,
    // HEL-2346: what a PostgreSQL server's answers are checked against; MySQL does not read it.
    answerLimits: PgAnswerLimits = PgAnswerLimits.of(SqlReadCaps.default)
)

/** HEL-998 / HEL-2088: what the factories consult. They are instantiated reflectively by the drivers, so the per-call state travels
 *  on thread-locals set by `SqlConnectorDriver.connect` around the synchronous `DriverManager.getConnection`: the connect-time
 *  predicate (HEL-998) and the pinned [[ConnectTarget]] (HEL-2088). A predicate absent means the production denylist, and a target
 *  absent means the pinned factories refuse (fail closed), so a connect that somehow bypassed `connect` can reach nothing. */
object EgressConnectGuard {
  private val current = ThreadLocal.withInitial[Option[InetAddress => Boolean]](() => None)
  private val pinned  = ThreadLocal.withInitial[Option[ConnectTarget]](() => None)

  def isBlocked(addr: InetAddress): Boolean =
    current.get().fold(ContentSourceSupport.isBlockedAddress(addr))(_(addr))

  /** The target of the `connect` running on this thread, if any. */
  def currentTarget: Option[ConnectTarget] = pinned.get()

  def withPredicate[T](predicate: InetAddress => Boolean)(body: => T): T = {
    val previous = current.get()
    current.set(Some(predicate))
    try body
    finally current.set(previous)
  }

  /** Pins the connects made inside `body` (on this thread) to `target` and applies its predicate. */
  def withTarget[T](target: ConnectTarget)(body: => T): T = {
    val previous = pinned.get()
    pinned.set(Some(target))
    try withPredicate(target.predicate)(body)
    finally pinned.set(previous)
  }

  private[connectors] def refuse(msg: String): Nothing = throw new EgressConnectRefusedException(msg)

  private[connectors] val NoTargetMessage = "Egress refused: connect without a validated destination is not permitted"
}

/** A `Socket` that validates the `InetAddress` it is actually asked to connect to — never a
 *  hostname, never a re-resolution — and refuses before `super.connect` opens any TCP connection.
 *  An unresolved address (null `getAddress`) is refused: fail closed. `predicate` (the pinned target's) takes precedence over the
 *  thread-local one, so a socket made on a driver thread (a MySQL query-cancel session) still applies the connect's own predicate. */
class EgressValidatingSocket(predicate: Option[InetAddress => Boolean] = None) extends Socket {
  private def blocked(a: InetAddress): Boolean = predicate.fold(EgressConnectGuard.isBlocked(a))(_(a))

  final override def connect(endpoint: SocketAddress, timeout: Int): Unit = {
    val address = endpoint match {
      case isa: InetSocketAddress => Option(isa.getAddress)
      case _                      => None
    }
    address match {
      case Some(a) if !blocked(a) => super.connect(endpoint, timeout)
      case Some(a) =>
        close()
        throw new EgressConnectRefusedException(s"Egress refused: connect to a blocked address (${a.getHostAddress}) is not permitted")
      case None =>
        close()
        throw new EgressConnectRefusedException("Egress refused: connect to an unresolved address is not permitted")
    }
  }
}

/** pgjdbc `socketFactory` (HEL-2088): pins the TCP connect to the address the injected resolver returned and the egress policy
 *  validated, so pgjdbc never looks the host up itself.
 *
 *  pgjdbc builds one factory per connection with the `(Properties)` constructor, on the connecting thread (Helio sets
 *  `loginTimeout=0`), where this captures the [[ConnectTarget]] of the running `SqlConnectorDriver.connect`. `createSocket()` returns a
 *  socket ALREADY connected to `validated.head` (re-validated by the socket against the predicate), and `PGStream.createSocket`
 *  skips its own lookup and connect when `socket.isConnected`. The startup retries, the SSL fallback streams and the query-cancel
 *  stream (which runs on a timer thread, where no thread-local is set) reuse this one instance, so every one of them connects only to
 *  the captured, validated address. It pins `validated.head` ONLY: no failover across several validated addresses, matching
 *  pgjdbc's previous single `getByName`. A factory built with no target refuses (fail closed). The host/port overloads pgjdbc does not
 *  call connect only to a member of the pinned set on the pinned port, and the host-name overloads refuse.
 *
 *  The connect timeout is the connection's `connectTimeout` property (pgjdbc's default), captured once in the constructor: it
 *  does not shrink with pgjdbc's remaining-timeout across startup retries, and the cancel stream uses it rather than pgjdbc's
 *  `cancelSignalTimeout`. */
final class PgEgressSocketFactory(props: Properties) extends SocketFactory {
  private val target: Option[ConnectTarget] = EgressConnectGuard.currentTarget
  private val connectTimeoutMs: Int         = PGProperty.CONNECT_TIMEOUT.getInt(props) * 1000

  private def pinnedTarget: ConnectTarget = target.getOrElse(EgressConnectGuard.refuse(EgressConnectGuard.NoTargetMessage))

  private def connectedTo(t: ConnectTarget, address: InetAddress, local: Option[InetSocketAddress]): Socket = {
    val s = new PgCheckedSocket(Some(t.predicate), t.answerLimits)
    t.sockets.opening().hold(s)
    try {
      local.foreach(s.bind(_))
      s.connect(new InetSocketAddress(address, t.port), connectTimeoutMs)
      s
    } catch { case e: Throwable => try s.close() catch { case _: IOException => () }; throw e }
  }

  override def createSocket(): Socket = {
    val t = pinnedTarget
    connectedTo(t, t.validated.head, None)
  }

  private def memberOfPinned(address: InetAddress, port: Int): ConnectTarget = {
    val t = pinnedTarget
    if (port != t.port || !t.validated.contains(address)) EgressConnectGuard.refuse("Egress refused: connect to an address that is not the validated destination is not permitted")
    t
  }

  override def createSocket(host: String, port: Int): Socket =
    EgressConnectGuard.refuse("Egress refused: a host name is never resolved by the driver; only the validated address is connected")

  override def createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
    EgressConnectGuard.refuse("Egress refused: a host name is never resolved by the driver; only the validated address is connected")

  override def createSocket(host: InetAddress, port: Int): Socket =
    connectedTo(memberOfPinned(host, port), host, None)

  override def createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
    connectedTo(memberOfPinned(address, port), address, Some(new InetSocketAddress(localAddress, localPort)))
}

/** mysql-connector-j `socketFactory` (HEL-2088): keeps the driver's TLS upgrade and timeout bookkeeping (`StandardSocketFactory`) but
 *  replaces `connect`'s own `InetAddress.getAllByName` with a loop over the addresses the injected resolver returned and the egress
 *  policy validated, in the resolver's order (so failover still works).
 *
 *  Query-cancel (`queryTimeout`) opens a SECOND session on a new thread, with a new factory but the same `PropertySet` instance as the
 *  original, where no thread-local is set. The first `connect` therefore registers its target in an identity-keyed weak map keyed by
 *  that `PropertySet`, and a factory with no thread-local target looks it up there: the cancel connects only to the validated
 *  addresses of the original connect, with the original predicate. No target anywhere refuses (fail closed). `DefaultPropertySet`
 *  does not override `equals`/`hashCode`, so the weak map is identity-keyed and an entry dies with its session's property set. */
final class MysqlEgressSocketFactory extends StandardSocketFactory {
  override protected def createSocket(props: PropertySet): Socket = new EgressValidatingSocket()

  override def connect[T <: Closeable](hostname: String, portNumber: Int, pset: PropertySet, loginTimeout: Int): T = {
    this.loginTimeoutCountdown = loginTimeout
    if (pset == null) throw new SocketException("Unable to create socket")
    val target = MysqlEgressSocketFactory.targetFor(pset)
    if (portNumber != target.port) EgressConnectGuard.refuse("Egress refused: connect to a port that is not the validated destination's is not permitted")
    this.host = hostname
    this.port = portNumber
    val connectTimeout = pset.getIntegerProperty(PropertyKey.connectTimeout).getValue
    if (target.validated.isEmpty) throw new SocketException("No addresses for host")
    var lastException: SocketException = null
    // One call is one connection, so every address tried shares one holder, and a cancel connection's one limit.
    val sockets                        = target.sockets.opening()
    val it                             = target.validated.iterator
    while (this.rawSocket == null && it.hasNext) {
      val address = it.next()
      try {
        this.rawSocket = new EgressValidatingSocket(Some(target.predicate))
        sockets.hold(this.rawSocket)
        configureSocket(this.rawSocket, pset)
        this.rawSocket.connect(new InetSocketAddress(address, portNumber), getRealTimeout(connectTimeout))
      } catch {
        case ex: SocketException =>
          lastException = ex
          resetLoginTimeCountdown()
          this.rawSocket = null
      }
    }
    if (this.rawSocket == null) throw lastException
    resetLoginTimeCountdown()
    this.sslSocket = this.rawSocket
    this.rawSocket.asInstanceOf[T]
  }
}

/** HEL-2264: what a login step on a cancel connection asks of the factory's pins, without naming the factory. */
private[connectors] object SqlCancelLimit {
  def of(pset: PropertySet): Option[SqlConnectDeadline] = MysqlEgressSocketFactory.cancelDeadline(pset)
}

object MysqlEgressSocketFactory {
  private val pins = Collections.synchronizedMap(new WeakHashMap[PropertySet, ConnectTarget]())

  /** The limit of the latest cancel connection of the session with this `PropertySet`, if a connect registered one; refuses nothing. */
  private[connectors] def cancelDeadline(pset: PropertySet): Option[SqlConnectDeadline] = Option(pins.get(pset)).flatMap(_.sockets.cancelDeadline)

  /** The thread's own target (registered for this session's `PropertySet` so a later cancel session finds it), else the one a
   *  previous connect of the same `PropertySet` registered, else a refusal. */
  private[connectors] def targetFor(pset: PropertySet): ConnectTarget =
    EgressConnectGuard.currentTarget match {
      case Some(t) => pins.put(pset, t); t
      case None    => Option(pins.get(pset)).getOrElse(EgressConnectGuard.refuse(EgressConnectGuard.NoTargetMessage))
    }
}
