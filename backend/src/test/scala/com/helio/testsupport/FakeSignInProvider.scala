package com.helio.testsupport

import org.apache.pekko.http.scaladsl.model.{HttpResponse, Uri}

import java.nio.charset.StandardCharsets.US_ASCII
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.{CompletableFuture, ConcurrentHashMap, ConcurrentLinkedQueue, TimeUnit}
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.jdk.CollectionConverters._

/** HEL-2275: an authorization-code provider over the [[FakeOAuthServers]] pair: a consent step that is a method call, a token endpoint that
 *  checks PKCE and the redirect address and whose refresh tokens work once, and an API that accepts only tokens that are still good. */
final class FakeSignInProvider(fakes: FakeOAuthServers)(implicit ec: ExecutionContext) {

  private final case class Consent(challenge: String, redirectUri: String)

  private val codes    = new ConcurrentHashMap[String, Consent]()
  private val live     = ConcurrentHashMap.newKeySet[String]()
  private val accepted = ConcurrentHashMap.newKeySet[String]()
  private val handedOut = new ConcurrentLinkedQueue[String]()
  private val numbers  = new AtomicInteger(0)

  /** `None`: the token reply names no lifetime. */
  val lifetime        = new AtomicReference[Option[Long]](Some(3600L))
  val issuesRefresh   = new AtomicReference[Boolean](true)
  /** A refresh reply with no `refresh_token`: the one sent stays good. */
  val rotatesRefresh  = new AtomicReference[Boolean](true)
  val delay           = new AtomicReference[FiniteDuration](Duration.Zero)
  /** The next `n` refreshes are carried out and never answered. */
  val loseReplies     = new AtomicInteger(0)
  val refreshOverride = new AtomicReference[Option[HttpResponse]](None)
  val refreshes       = new AtomicInteger(0)
  val exchanges       = new AtomicInteger(0)
  /** Runs when a refresh arrives, before it is answered. */
  val onRefresh       = new AtomicReference[() => Unit](() => ())

  val authorizationUrl: String = "https://auth.fake.test/authorize?prompt=consent"

  def install(): Unit = {
    fakes.reset(); codes.clear(); live.clear(); accepted.clear(); handedOut.clear(); numbers.set(0); refreshes.set(0); exchanges.set(0); loseReplies.set(0)
    lifetime.set(Some(3600L)); issuesRefresh.set(true); rotatesRefresh.set(true); delay.set(Duration.Zero); refreshOverride.set(None)
    onRefresh.set(() => ())
    fakes.tokenReply.set((_, seen) => token(Uri.Query(seen.body).toMap))
    fakes.apiReply.set { seen =>
      val bearer = seen.authorization.map(_.stripPrefix("Bearer "))
      Future.successful(
        if (bearer.exists(accepted.contains)) FakeOAuthServers.json("""[{"id":1},{"id":2}]""")
        else FakeOAuthServers.json("""{"error":"expired token"}""", 401))
    }
  }

  /** The person consents at `url` (what the start route answered): the code and state the provider sends the browser back with. */
  def authorize(url: String): (String, String) = {
    val query = Uri(url).query().toMap
    val code  = s"code-${numbers.incrementAndGet()}"
    codes.put(code, Consent(query("code_challenge"), query("redirect_uri")))
    code -> query("state")
  }

  /** Access tokens issued so far no longer work at the API; refresh tokens still do. */
  def revokeAccess(): Unit = accepted.clear()

  /** The whole grant is withdrawn. */
  def revoke(): Unit = { accepted.clear(); live.clear() }

  def issuedAccess: Vector[String]  = handedOut.asScala.toVector.filter(_.startsWith("access-"))
  def issuedRefresh: Vector[String] = handedOut.asScala.toVector.filter(_.startsWith("refresh-"))

  private def challengeOf(verifier: String): String =
    Base64.getUrlEncoder.withoutPadding.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII)))

  private def refused: Future[HttpResponse] = Future.successful(FakeOAuthServers.json("""{"error":"invalid_grant"}""", 400))

  private def issue(refresh: Boolean): HttpResponse = {
    val n = numbers.incrementAndGet()
    accepted.add(s"access-$n")
    handedOut.add(s"access-$n")
    if (refresh) { live.add(s"refresh-$n"); handedOut.add(s"refresh-$n") }
    val fields = Vector(s""""access_token":"access-$n"""", """"token_type":"Bearer"""") ++
      lifetime.get.map(s => s""""expires_in":$s""") ++ (if (refresh) Some(s""""refresh_token":"refresh-$n"""") else None)
    FakeOAuthServers.json(fields.mkString("{", ",", "}"))
  }

  private def later(response: => HttpResponse): Future[HttpResponse] = {
    val promise = Promise[HttpResponse]()
    CompletableFuture.delayedExecutor(delay.get.toMillis, TimeUnit.MILLISECONDS)
      .execute(() => { promise.success(response); () })
    promise.future
  }

  private def token(form: Map[String, String]): Future[HttpResponse] = form.get("grant_type") match {
    case Some("authorization_code") =>
      exchanges.incrementAndGet()
      Option(codes.remove(form.getOrElse("code", ""))) match {
        case Some(c) if form.get("code_verifier").exists(v => challengeOf(v) == c.challenge) && form.get("redirect_uri").contains(c.redirectUri) =>
          later(issue(issuesRefresh.get))
        case _ => refused
      }
    case Some("refresh_token") =>
      refreshes.incrementAndGet()
      onRefresh.get.apply()
      val sent = form.getOrElse("refresh_token", "")
      refreshOverride.get match {
        case Some(response) => Future.successful(response)
        case None if !live.contains(sent) => refused
        case None =>
          if (rotatesRefresh.get) live.remove(sent)
          if (loseReplies.getAndUpdate(n => math.max(0, n - 1)) > 0) { issue(rotatesRefresh.get); Promise[HttpResponse]().future }
          else later(issue(rotatesRefresh.get))
      }
    case _ => Future.successful(FakeOAuthServers.json("""{"error":"unsupported_grant_type"}""", 400))
  }
}
