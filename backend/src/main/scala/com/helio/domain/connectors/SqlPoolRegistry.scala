package com.helio.domain.connectors

import com.helio.domain.model.{DataSourceId, SqlSourceConfig, UserId}

import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.sql.Connection
import java.util.concurrent.{Executors, ScheduledExecutorService, ThreadFactory, TimeUnit}
import scala.collection.mutable
import scala.collection.mutable.ListBuffer
import scala.util.Try

/** HEL-534 design D1/D3/D5: the process-wide map of per-source pools. Key = (source id, owner id); a pool also carries the
 *  fingerprint of the credentials it was made for, and a different fingerprint replaces (closes) it. Closing and connecting
 *  never happen under the registry lock. `opener` is the physical connect (default: the unchanged `SqlConnectorDriver.connect`
 *  chokepoint, called on the borrowing thread). Only a registry built with `startSweeper = true` (the default one) owns a
 *  daemon sweep thread; `closeAll` shuts it down.
 *
 *  The password never appears in the key, a log line or a name: the fingerprint is a SHA-256 digest and a pool's only
 *  identity in logs is the source id. */
final class SqlPoolRegistry(
    val bounds: SqlPoolBounds = SqlPoolBounds(),
    val clock: () => Long = () => System.currentTimeMillis(),
    val opener: (SqlSourceConfig, String => Try[Array[InetAddress]], (String, InetAddress) => Boolean) => Connection =
      (config, resolveHost, isBlocked) => SqlConnectorDriver.connect(config, resolveHost, isBlocked),
    startSweeper: Boolean = false
) {

  private type Key = (DataSourceId, UserId)

  private val lock  = new Object
  private val pools = mutable.LinkedHashMap.empty[Key, SqlConnectionPool]

  private val sweeper: Option[ScheduledExecutorService] =
    if (!startSweeper) None
    else {
      val ex = Executors.newSingleThreadScheduledExecutor(new ThreadFactory {
        override def newThread(r: Runnable): Thread = { val t = new Thread(r, "sql-pool-sweeper"); t.setDaemon(true); t }
      })
      ex.scheduleWithFixedDelay(() => Try(sweep()), 60, 60, TimeUnit.SECONDS)
      Some(ex)
    }

  def poolCount: Int                   = lock.synchronized(pools.size)
  def idleCount(id: DataSourceId): Int = lock.synchronized(pools.collect { case ((sid, _), p) if sid == id => p.idleCount }.sum)

  /** The pool for this source and credentials: created on a miss (evicting the least-recently-borrowed pool past
   *  `maxPools`), replaced on a fingerprint change, touched either way. Sweeps the other pools first. */
  private[connectors] def poolFor(id: DataSourceId, owner: UserId, fingerprint: String): SqlConnectionPool = {
    val doomed = ListBuffer.empty[SqlConnectionPool]
    val pool = lock.synchronized {
      val key = (id, owner)
      val current = pools.get(key) match {
        case Some(p) if p.fingerprint == fingerprint && !p.isClosed => p
        case other =>
          other.foreach { p => pools.remove(key); doomed += p }
          while (pools.size >= bounds.maxPools) {
            val oldest = pools.minBy(_._2.lastBorrow)._1
            doomed += pools.remove(oldest).get
          }
          val fresh = new SqlConnectionPool(fingerprint, bounds, clock)
          pools.put(key, fresh)
          fresh
      }
      current.touch()
      current
    }
    doomed.foreach(_.close())
    sweepOthers(pool)
    pool
  }

  /** The borrow was refused by the shape or egress re-check: close this source's pool, if it has one. Creates none and
   *  evicts no other source's pool. */
  private[connectors] def discard(id: DataSourceId, owner: UserId): Unit =
    lock.synchronized(pools.remove((id, owner))).foreach(_.close())

  /** Close expired connections and any pool with no borrow for the pool idle timeout. */
  def sweep(): Unit = sweepOthers(null)

  private def sweepOthers(except: SqlConnectionPool): Unit = {
    val snapshot = lock.synchronized(pools.toList)
    snapshot.foreach { case (key, p) =>
      if (p ne except) {
        val pastIdle = p.sweep()
        if (pastIdle) {
          val removed = lock.synchronized(if (pools.get(key).contains(p)) { pools.remove(key); true } else false)
          if (removed) p.close()
        }
      }
    }
  }

  /** HEL-534 D7: a deleted source's pool on this server. */
  def evict(id: DataSourceId): Unit = {
    val gone = lock.synchronized {
      val keys = pools.keys.filter(_._1 == id).toList
      keys.flatMap(pools.remove)
    }
    gone.foreach(_.close())
  }

  /** Server shutdown: close every pool and stop the sweep thread (if this registry owns one). */
  def closeAll(): Unit = {
    sweeper.foreach(_.shutdownNow())
    val gone = lock.synchronized { val all = pools.values.toList; pools.clear(); all }
    gone.foreach(_.close())
  }
}

object SqlPoolRegistry {

  /** SHA-256 over length-prefixed fields (no concatenation ambiguity), hex; never logged. */
  def fingerprint(config: SqlSourceConfig): String = {
    val md = MessageDigest.getInstance("SHA-256")
    Seq(config.dialect, config.host, config.port.toString, config.database, config.user, config.password, config.tlsMode.wire).foreach { f =>
      val bytes = f.getBytes(StandardCharsets.UTF_8)
      md.update(ByteBuffer.allocate(4).putInt(bytes.length).array())
      md.update(bytes)
    }
    md.digest().map(b => f"${b & 0xff}%02x").mkString
  }

  lazy val default: SqlPoolRegistry = new SqlPoolRegistry(startSweeper = true)
}
