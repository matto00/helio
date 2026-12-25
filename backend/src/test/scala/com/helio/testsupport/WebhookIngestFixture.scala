package com.helio.testsupport

import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.ApiTokenRepository
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** One answer of the route tree, with its body read. */
final case class Reply(status: Int, body: String, headers: Vector[(String, String)]) {
  def json: JsObject = body.parseJson.asJsObject
}

/** HEL-604: the full route tree (non-bypass app pool, `webhookSource` on for owner-tier users) and the calls of the webhook source.
 *  Users A and B are `owner` tier (flag on), C is `free` (flag off). */
abstract class WebhookIngestFixture extends TwoUserRlsApiFixture {

  override protected def featureFlagsFor: FeatureFlagResolver =
    FeatureFlagResolver.build(FeatureFlags.all, Some("webhookSource=owner"), log = FeatureFlagLog.Silent)
  override protected def auditEventRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): AuditEventRepository = new AuditEventRepository(ctx)(ec)
  override protected def apiTokenRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): ApiTokenRepository = new ApiTokenRepository(ctx)(ec)

  protected lazy val patRaw: String = "helio_pat_" + UUID.randomUUID().toString.replace("-", "")

  override def beforeAll(): Unit = {
    super.beforeAll()
    await(privilegedDb.run(sqlu"UPDATE users SET tier = 'owner' WHERE id IN ($userA::uuid, $userB::uuid)"))
    // The token mint checks a live `user_sessions` row (the fixture's session lookup is a stub over the same raw values).
    for (u <- Seq(userA, userB, userC)) seedSession(u)
    await(privilegedDb.run(
      sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, created_at)
             VALUES (${UUID.randomUUID().toString}::uuid, $userA::uuid, ${TokenHashing.sha256Hex(patRaw)}, 'pat', now())"""
    ))
  }

  protected def seedSession(user: String): Unit = {
    await(privilegedDb.run(
      sqlu"""INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at)
             VALUES (${TokenHashing.sha256Hex(tokenOf(user))}, $user::uuid, now(), now() + interval '1 day')"""
    ))
    ()
  }

  protected def endSession(user: String): Unit = {
    await(privilegedDb.run(sqlu"DELETE FROM user_sessions WHERE user_id = $user::uuid"))
    ()
  }

  private lazy val handler: HttpRequest => Future[HttpResponse] = Route.toFunction(routes)(system.classicSystem)

  private def read(response: HttpResponse): Future[Reply] =
    response.entity.toStrict(20.seconds, 16L * 1024 * 1024)(materializer).map { e =>
      val hs = response.headers.map(h => h.name() -> h.value()).toVector
      Reply(response.status.intValue(), e.data.utf8String, hs)
    }(system.dispatcher)

  protected def sendF(request: HttpRequest): Future[Reply] = handler(request).flatMap(read)(system.dispatcher)
  protected def send(request: HttpRequest): Reply          = Await.result(sendF(request), 30.seconds)

  protected def ingestUri(sourceId: String): String = s"/api/ingest/webhook/$sourceId"

  /** The typed header, as the server parses a well-formed one: the app's own authentication only reads that form. */
  protected def bearer(token: String): Authorization = Authorization(OAuth2BearerToken(token))

  protected def delivery(
      sourceId: String,
      token: Option[String],
      body: String,
      contentType: ContentType = ContentTypes.`application/json`,
      extra: Seq[HttpHeader] = Nil
  ): HttpRequest = {
    val entity: RequestEntity = HttpEntity(contentType.asInstanceOf[ContentType.NonBinary], ByteString(body))
    val base = HttpRequest(HttpMethods.POST, ingestUri(sourceId), entity = entity)
    (token.map(bearer).toSeq ++ extra).foldLeft(base)(_ addHeader _)
  }

  /** A body sent in chunks: no declared length. `chunks` is read as the source is pulled. */
  protected def streamed(sourceId: String, token: String, chunks: Source[ByteString, Any]): HttpRequest =
    HttpRequest(HttpMethods.POST, ingestUri(sourceId), entity = HttpEntity(ContentTypes.`application/json`, chunks))
      .addHeader(bearer(token))

  protected def post(sourceId: String, token: String, body: String): Reply = send(delivery(sourceId, Some(token), body))

  protected def createSource(user: String, rootSelector: Option[String] = None, name: String = "hook"): String = {
    val config = rootSelector.fold(JsObject.empty)(s => JsObject("rootSelector" -> JsString(s)))
    val body   = JsObject("name" -> JsString(name), "type" -> JsString("webhook"), "config" -> config).compactPrint
    val reply  = send(req(HttpMethods.POST, "/api/sources", user, Some(body)))
    assert(reply.status == 201, s"create answered ${reply.status}: ${reply.body}")
    reply.json.fields("source").asJsObject.fields("id").convertTo[String](DefaultJsonProtocol.StringJsonFormat)
  }

  protected def mintReply(user: String, sourceId: String): Reply =
    send(req(HttpMethods.POST, s"/api/data-sources/$sourceId/ingest-token", user))

  protected def mint(user: String, sourceId: String): String = {
    val reply = mintReply(user, sourceId)
    assert(reply.status == 201, s"token create answered ${reply.status}: ${reply.body}")
    reply.json.fields("token").convertTo[String](DefaultJsonProtocol.StringJsonFormat)
  }

  /** A fresh source of user A with a fresh token (each test its own: the per-source rate limit). */
  protected def newHook(rootSelector: Option[String] = None, user: String = userA): (String, String) = {
    val id = createSource(user, rootSelector)
    id -> mint(user, id)
  }

  protected def previewRows(sourceId: String, user: String = userA): Vector[JsValue] = {
    val reply = send(req(HttpMethods.GET, s"/api/sources/$sourceId/preview", user))
    assert(reply.status == 200, s"preview answered ${reply.status}: ${reply.body}")
    reply.json.fields("rows").asInstanceOf[JsArray].elements
  }

  /** The stored facts a delivery changes, read with the RLS-bypassing pool. */
  protected def storedPayloads(sourceId: String): Vector[String] =
    await(privilegedDb.run(sql"SELECT rows FROM webhook_payloads WHERE data_source_id = $sourceId ORDER BY seq".as[String]))

  protected def storedSchema(sourceId: String): String =
    await(privilegedDb.run(sql"SELECT inferred_schema::text FROM data_sources WHERE id = $sourceId".as[String].head))

  protected def auditRows(): Vector[String] =
    await(privilegedDb.run(sql"SELECT row_to_json(a)::text FROM audit_events a".as[String]))
}
