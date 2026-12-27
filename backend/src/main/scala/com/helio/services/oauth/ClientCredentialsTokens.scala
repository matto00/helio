package com.helio.services.oauth

import com.helio.domain.connectors.{ClientCredentialsSettings, ClientCredentialsTokenSource, IssuedToken, OAuthTokenMessages}
import com.helio.domain.model.{Connector, ConnectorId}

import java.util.{LinkedHashMap => JLinkedHashMap}
import java.util.concurrent.{CompletableFuture, TimeUnit}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.control.NonFatal

/** HEL-595 D3: the access tokens of this process, in memory only, one entry per Connector. An entry belongs to one version (the credential
 *  row and the settings block), so a rotation or an edit never serves an old token. Concurrent reads of one version share one fetch, its
 *  failure included; a failed fetch leaves no entry. The secret is decrypted only when a fetch is needed. An entry also holds what an API
 *  error text must not show, the secret and its Basic value (never used to fetch); it is removed at the token's expiry at the latest (`later`). */
final class ClientCredentialsTokens(
    fetch: (String, ClientCredentialsSettings, String) => Future[Either[String, FetchedToken]],
    nanos: () => Long = () => System.nanoTime(),
    maxEntries: Int = 1000,
    later: (FiniteDuration, Runnable) => Unit = ClientCredentialsTokens.delayed
)(implicit ec: ExecutionContext)
    extends ClientCredentialsTokenSource {

  private type Version = (String, ClientCredentialsSettings)

  private final class Held(val value: String, val reuseUntil: Long, val expiresAt: Long, val redact: Vector[String])

  /** `token` is set once the fetch succeeded; until then `fetched` is what the waiters wait on. */
  private final class Entry(val version: Version) {
    val fetched: Promise[Either[String, IssuedToken]] = Promise()
    var token: Option[Held]                           = None
  }

  private val lock = new Object
  // Access order: the first entry is the least recently used.
  private val entries = new JLinkedHashMap[String, Entry](16, 0.75f, true)

  def token(connector: Connector, settings: ClientCredentialsSettings, secret: () => Future[Either[String, String]]): Future[Either[String, IssuedToken]] = {
    val id                = connector.id.value
    val version: Version = (connector.credentialId.fold("")(_.value), settings)
    val (entry, start, cached) = lock.synchronized {
      Option(entries.get(id)).filter(_.version == version) match {
        case Some(e) if e.token.isEmpty                  => (e, false, None)
        case Some(e) if e.token.exists(nanos() < _.reuseUntil) => (e, false, e.token)
        case _ =>
          val e = new Entry(version)
          makeRoom(id)
          entries.put(id, e)
          (e, true, None)
      }
    }
    cached match {
      case Some(h) => Future.successful(Right(IssuedToken(h.value, fromCache = true, h.redact)))
      case None =>
        if (start) load(id, entry, settings, secret)
        entry.fetched.future
    }
  }

  def refused(connector: Connector, token: IssuedToken): Unit = lock.synchronized {
    val id = connector.id.value
    if (Option(entries.get(id)).exists(_.token.exists(_.value == token.value))) { entries.remove(id); () }
  }

  /** The entry goes at once. A fetch in progress for it answers its waiting reads and is not cached ([[load]] stores only into the entry it
   *  was started for). */
  def forget(connectorId: ConnectorId): Unit = lock.synchronized {
    entries.remove(connectorId.value)
    ()
  }

  /** The entries held now, expired ones not yet removed included. */
  private[helio] def size: Int = lock.synchronized(entries.size)

  /** Removes the entry of `id` at its token's expiry, so it does not wait for a read. It captures the id only: an entry removed or replaced
   *  earlier is not kept alive by the timer, and a newer token is left alone. */
  private def expireAfter(id: String, life: FiniteDuration): Unit =
    later(life, () => lock.synchronized {
      if (Option(entries.get(id)).exists(_.token.exists(nanos() >= _.expiresAt))) { entries.remove(id); () }
    })

  private def load(id: String, entry: Entry, settings: ClientCredentialsSettings, secret: () => Future[Either[String, String]]): Unit = {
    def run: Future[Either[String, (IssuedToken, Held)]] = secret().flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(clear) =>
        // Life counts from before the request is sent.
        val asked = nanos()
        fetch(id, settings, clear).map(_.map { fetched =>
          val life   = fetched.lifetime
          val margin = ClientCredentialsTokenSource.LongestRead.min(life / 2)
          // The redaction matches escaped and encoded spellings itself (`RedactionMatcher`); the Basic value is a different string.
          val redact = Vector(clear, OAuthTokenClient.basicToken(settings.clientId, clear))
          val held   = new Held(fetched.accessToken, asked + (life - margin).toNanos, asked + life.toNanos, redact)
          (IssuedToken(fetched.accessToken, fromCache = false, redact), held)
        })
    }
    Future.unit.flatMap(_ => run).recover { case NonFatal(_) => Left(OAuthTokenMessages.Unavailable) }.foreach { outcome =>
      lock.synchronized {
        // Only the entry this fetch was started for: a newer version has its own.
        if (entries.get(id) eq entry) outcome match {
          case Right((_, held)) =>
            entry.token = Some(held)
            expireAfter(id, (held.expiresAt - nanos()).nanos.max(Duration.Zero))
          case Left(_) => entries.remove(id); ()
        }
      }
      entry.fetched.success(outcome.map(_._1))
    }
  }

  /** Called under the lock before a new entry for `id` is put: expired entries go first, then the least recently used. */
  private def makeRoom(id: String): Unit =
    if (!entries.containsKey(id) && entries.size >= maxEntries) {
      val now = nanos()
      entries.values.removeIf(e => e.token.exists(now >= _.expiresAt))
      val oldest = entries.keySet.iterator
      while (entries.size >= maxEntries && oldest.hasNext) { oldest.next(); oldest.remove() }
    }
}

object ClientCredentialsTokens {
  /** Runs `task` once, `after` from now, on the JDK's delayed executor. */
  private def delayed(after: FiniteDuration, task: Runnable): Unit =
    CompletableFuture.delayedExecutor(after.toNanos, TimeUnit.NANOSECONDS).execute(task)
}
