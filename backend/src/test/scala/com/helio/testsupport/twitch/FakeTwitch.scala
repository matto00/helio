package com.helio.testsupport.twitch

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import spray.json._

import java.net.{InetAddress, InetSocketAddress, URLDecoder}
import java.nio.charset.StandardCharsets
import java.util.concurrent.{ConcurrentLinkedQueue, Executors}
import java.util.concurrent.atomic.AtomicInteger
import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters._

/** One request the fake received. Header names are lowercased; `params` merges the query and a form body. */
final case class FakeRequest(method: String, path: String, params: Map[String, String], headers: Map[String, String])

/** A scripted reply: `delayMillis` is slept before it is sent. */
final case class FakeReply(status: Int, body: String, headers: Map[String, String] = Map.empty, delayMillis: Long = 0L)

/** A local stand-in for `id.twitch.tv` and `api.twitch.tv` on loopback port 0. It never leaves the machine. Refresh tokens are single use: a
 *  second exchange of the same one answers Twitch's invalid-token `400`. */
final class FakeTwitch {

  val ClientId     = "fake-client-id"
  val ClientSecret = "fake-client-secret-DO-NOT-LEAK"
  val GoodCode     = "fake-auth-code-DO-NOT-LEAK"
  val Scope        = "moderator:read:followers"

  private val counter = new AtomicInteger(0)
  private val pool    = Executors.newFixedThreadPool(16)
  private val server  = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 64)

  val requests      = new ConcurrentLinkedQueue[FakeRequest]()
  private val live  = TrieMap.empty[String, Boolean] // refresh token -> unused
  private val valid = TrieMap.empty[String, Boolean] // access token -> accepted
  /** Every access and refresh token ever issued, for the leak spec. */
  val issued = new ConcurrentLinkedQueue[String]()

  @volatile var userId: String                = "1001"
  @volatile var login: String                 = "streamer_one"
  @volatile var grantedScopes: Vector[String] = Vector(Scope)
  @volatile var validateClientId: String      = ClientId
  @volatile var expiresIn: Long               = 14400L
  @volatile var tokenDelayMillis: Long        = 0L
  @volatile var refreshOverride: Option[FakeReply]  = None
  @volatile var exchangeOverride: Option[FakeReply] = None
  @volatile var validateOverride: Option[FakeReply] = None
  @volatile var validateDelayMillis: Long     = 0L
  private val scripted                        = new ConcurrentLinkedQueue[FakeReply]()
  @volatile var apiAlways: Option[FakeReply]  = None

  @volatile var streamData: Vector[JsObject] = Vector(FakeTwitch.liveStream)
  @volatile var followerTotal: Int           = 2
  @volatile var followers: Vector[JsObject]  = FakeTwitch.twoFollowers

  val base: String = {
    server.setExecutor(pool)
    server.createContext("/", (ex: HttpExchange) => handle(ex))
    server.start()
    s"http://127.0.0.1:${server.getAddress.getPort}"
  }

  def stop(): Unit = { server.stop(0); pool.shutdownNow(); () }

  def reset(): Unit = {
    requests.clear(); scripted.clear(); issued.clear(); live.clear(); valid.clear()
    userId = "1001"; login = "streamer_one"; grantedScopes = Vector(Scope); validateClientId = ClientId; expiresIn = 14400L
    tokenDelayMillis = 0L; refreshOverride = None; exchangeOverride = None; validateOverride = None; validateDelayMillis = 0L
    apiAlways = None
    streamData = Vector(FakeTwitch.liveStream); followerTotal = 2; followers = FakeTwitch.twoFollowers
  }

  /** Queues replies for the next helix calls, ahead of the default data. */
  def script(replies: FakeReply*): Unit = replies.foreach(scripted.add)

  /** The user removed Helio on Twitch: every token it holds is dead. */
  def revokeAll(): Unit = { live.clear(); valid.clear() }

  /** Access tokens stop being accepted; refresh tokens still work. */
  def killAccessTokens(): Unit = valid.clear()

  def seen: Vector[FakeRequest]                = requests.asScala.toVector
  def seenAt(path: String): Vector[FakeRequest] = seen.filter(_.path == path)
  def refreshCalls: Vector[FakeRequest]         = seenAt("/oauth2/token").filter(_.params.get("grant_type").contains("refresh_token"))
  def validateCalls: Vector[FakeRequest]        = seenAt("/oauth2/validate")
  def apiCalls: Vector[FakeRequest]             = seen.filter(_.path.startsWith("/helix/"))

  private def issueTokens(): (String, String) = {
    val n       = counter.incrementAndGet()
    val access  = s"fake-access-token-$n-DO-NOT-LEAK"
    val refresh = s"fake-refresh-token-$n-DO-NOT-LEAK"
    valid.put(access, true); live.put(refresh, true)
    issued.add(access); issued.add(refresh)
    (access, refresh)
  }

  private def tokenReply(): FakeReply = {
    val (access, refresh) = issueTokens()
    FakeReply(200, JsObject(
      "access_token" -> JsString(access), "refresh_token" -> JsString(refresh), "expires_in" -> JsNumber(expiresIn),
      "scope" -> JsArray(grantedScopes.map(JsString(_))), "token_type" -> JsString("bearer")
    ).compactPrint, delayMillis = tokenDelayMillis)
  }

  private def error(status: Int, message: String): FakeReply =
    FakeReply(status, JsObject("status" -> JsNumber(status), "message" -> JsString(message)).compactPrint)

  private def answer(req: FakeRequest): FakeReply = req.path match {
    case "/oauth2/token" if req.params.get("grant_type").contains("authorization_code") =>
      exchangeOverride.getOrElse(if (req.params.get("code").contains(GoodCode)) tokenReply() else error(400, "Invalid authorization code"))
    case "/oauth2/token" =>
      refreshOverride.getOrElse(req.params.get("refresh_token").flatMap(live.remove) match {
        case Some(_) => tokenReply()
        case None    => error(400, "Invalid refresh token").copy(delayMillis = tokenDelayMillis)
      })
    case "/oauth2/validate" =>
      val token = req.headers.getOrElse("authorization", "").split(" ").lastOption.getOrElse("")
      validateOverride.getOrElse(
        (if (valid.contains(token))
           FakeReply(200, JsObject(
             "client_id" -> JsString(validateClientId), "login" -> JsString(login), "user_id" -> JsString(userId),
             "scopes" -> JsArray(grantedScopes.map(JsString(_))), "expires_in" -> JsNumber(expiresIn)).compactPrint)
         else error(401, "invalid access token")).copy(delayMillis = validateDelayMillis)
      )
    case "/oauth2/revoke" => FakeReply(200, "")
    case path if path.startsWith("/helix/") =>
      Option(scripted.poll()).orElse(apiAlways).getOrElse {
        val token = req.headers.getOrElse("authorization", "").stripPrefix("Bearer ")
        if (!valid.contains(token) || !req.headers.get("client-id").contains(ClientId)) error(401, "Invalid OAuth token")
        else if (path == "/helix/streams") FakeReply(200, JsObject("data" -> JsArray(streamData)).compactPrint)
        else if (path == "/helix/channels/followers")
          FakeReply(200, JsObject("total" -> JsNumber(followerTotal), "data" -> JsArray(followers)).compactPrint)
        else error(404, "Not Found")
      }
    case _ => error(404, "Not Found")
  }

  private def decode(s: String): Map[String, String] =
    s.split("&").filter(_.contains("=")).map { pair =>
      val Array(k, v) = pair.split("=", 2)
      URLDecoder.decode(k, StandardCharsets.UTF_8) -> URLDecoder.decode(v, StandardCharsets.UTF_8)
    }.toMap

  private def handle(ex: HttpExchange): Unit =
    try {
      val body    = new String(ex.getRequestBody.readAllBytes(), StandardCharsets.UTF_8)
      val query   = Option(ex.getRequestURI.getRawQuery).getOrElse("")
      val headers = ex.getRequestHeaders.asScala.map { case (k, v) => k.toLowerCase -> v.asScala.mkString(",") }.toMap
      val req     = FakeRequest(ex.getRequestMethod, ex.getRequestURI.getPath, decode(query) ++ decode(body), headers)
      requests.add(req)
      val reply = answer(req)
      if (reply.delayMillis > 0) Thread.sleep(reply.delayMillis)
      val bytes = reply.body.getBytes(StandardCharsets.UTF_8)
      reply.headers.foreach { case (k, v) => ex.getResponseHeaders.add(k, v) }
      ex.sendResponseHeaders(reply.status, if (bytes.isEmpty) -1L else bytes.length.toLong)
      if (bytes.nonEmpty) ex.getResponseBody.write(bytes)
    } catch { case _: Throwable => () }
    finally ex.close()
}

object FakeTwitch {
  val liveStream: JsObject = JsObject(
    "user_id" -> JsString("1001"), "user_login" -> JsString("streamer_one"), "title" -> JsString("Speedrun night"),
    "game_name" -> JsString("Celeste"), "viewer_count" -> JsNumber(42), "started_at" -> JsString("2026-12-25T18:00:00Z")
  )

  def follower(n: Int): JsObject = JsObject(
    "user_id" -> JsString(s"9000$n"), "user_login" -> JsString(s"login_of_$n"), "user_name" -> JsString(s"Follower $n"),
    "followed_at" -> JsString("2026-12-20T10:00:00Z")
  )

  val twoFollowers: Vector[JsObject] = Vector(follower(2), follower(1))
}
