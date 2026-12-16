package com.helio.api

import com.helio.domain.model.{ApiTokenId, AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.auth.ApiTokenService
import com.helio.api.protocols.auth.CreateApiTokenRequest
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.security.MessageDigest
import java.time.{Duration, Instant}
import java.util.UUID
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-1858: creating and revoking a Personal Access Token takes a session; a PAT is refused with 403 and writes
 *  nothing. Every request goes through the full `ApiRoutes` tree with a really minted PAT, so a regression in the
 *  routing or the credential type (not only in the service) is caught. Also pins the 90-day default and 365-day
 *  maximum lifetime and the read-only PAT liveness probe `GET /api/auth/me` that helio-mcp relies on. */
class ApiTokenSessionOnlySpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with Eventually
    with ApiTokenAuthSupport {

  private def tokenCount(): Int =
    await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM api_tokens".as[Int].head))

  private def auditCount(actionLike: String): Int =
    await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM audit_events WHERE action LIKE $actionLike".as[Int].head))

  private def sha(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8")).map("%02x".format(_)).mkString

  "POST /api/tokens with a PAT" should {

    "be refused with 403 and create no token" in {
      cleanDb()
      val (_, pat) = createPat(sessionA, "bootstrap")
      tokenCount() shouldBe 1
      Post("/api/tokens", jsonEntity("""{"name":"minted-by-pat"}""")).addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
        responseAs[String].parseJson.asJsObject.fields should contain key "message"
      }
      tokenCount() shouldBe 1
    }

    "be refused before validation, so a bad body from a PAT is 403 not 400" in {
      cleanDb()
      val (_, pat) = createPat(sessionA, "bootstrap")
      Post("/api/tokens", jsonEntity("""{"name":"x","expiresInDays":999}""")).addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      tokenCount() shouldBe 1
    }
  }

  "DELETE /api/tokens/:id with a PAT" should {

    "be refused with 403 and leave the token authenticating" in {
      cleanDb()
      val (_, pat)               = createPat(sessionA, "bootstrap")
      val (victimId, victimRaw)  = createPat(sessionA, "victim")
      Delete(s"/api/tokens/$victimId").addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      tokenCount() shouldBe 2
      Get("/api/dashboards").addHeader(bearer(victimRaw)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    "refuse a PAT revoking itself" in {
      cleanDb()
      val (id, pat) = createPat(sessionA, "bootstrap")
      Delete(s"/api/tokens/$id").addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      tokenCount() shouldBe 1
    }
  }

  "A session" should {

    "still create then revoke a token" in {
      cleanDb()
      val (id, _) = createPat(sessionA, "session-made")
      Delete(s"/api/tokens/$id").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.NoContent
      }
      tokenCount() shouldBe 0
    }
  }

  "An unscoped PAT" should {

    "still list tokens (metadata only) with GET /api/tokens" in {
      cleanDb()
      val (_, pat) = createPat(sessionA, "bootstrap")
      Get("/api/tokens").addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    "still create a refresh family (PAT-only route, unchanged)" in {
      cleanDb()
      val body = JsObject(
        "clientIdHash" -> JsString(sha("c")),
        "resource"     -> JsString("https://mcp.example/mcp"),
        "jtiHash"      -> JsString(sha("j"))
      ).compactPrint
      val (_, pat) = createPat(sessionA, "bootstrap")
      Post("/api/mcp-refresh-families", jsonEntity(body)).addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
    }
  }

  "GET /api/auth/me as the PAT liveness probe" should {

    "answer 200 for a live PAT" in {
      cleanDb()
      val (_, pat) = createPat(sessionA, "bootstrap")
      Get("/api/auth/me").addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    "answer 401 for a revoked PAT" in {
      cleanDb()
      val (id, pat) = createPat(sessionA, "bootstrap")
      Delete(s"/api/tokens/$id").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.NoContent
      }
      Get("/api/auth/me").addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "answer 401 for an expired PAT" in {
      cleanDb()
      val (id, pat) = createPat(sessionA, "bootstrap")
      await(ctx.withSystemContext(sqlu"UPDATE api_tokens SET expires_at = now() - interval '1 day' WHERE id = $id::uuid"))
      Get("/api/auth/me").addHeader(bearer(pat)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "answer 403 for a scoped PAT" in {
      cleanDb()
      val pid          = seedPipelineOwnedBy(userIdA)
      val (_, scoped)  = createPat(sessionA, "scoped", Some(s"""{"name":"scoped","scopedPipelineIds":["$pid"]}"""))
      Get("/api/auth/me").addHeader(bearer(scoped)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }
  }

  "POST /api/tokens expiry" should {

    def createdAndExpiry(body: String): (Instant, Instant) =
      Post("/api/tokens", jsonEntity(body)).addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val fields = responseAs[String].parseJson.asJsObject.fields
        (Instant.parse(fields("createdAt").convertTo[String]), Instant.parse(fields("expiresAt").convertTo[String]))
      }

    "default to 90 days after creation when expiresInDays is absent" in {
      cleanDb()
      val (created, expires) = createdAndExpiry("""{"name":"x"}""")
      Duration.between(created, expires) shouldBe Duration.ofDays(90)
      val stored = await(ctx.withSystemContext(sql"SELECT expires_at IS NOT NULL FROM api_tokens".as[Boolean].head))
      stored shouldBe true
    }

    "accept the 365-day maximum" in {
      cleanDb()
      val (created, expires) = createdAndExpiry("""{"name":"x","expiresInDays":365}""")
      Duration.between(created, expires) shouldBe Duration.ofDays(365)
    }

    "refuse 366 days with 400 naming the maximum and create no token" in {
      cleanDb()
      Post("/api/tokens", jsonEntity("""{"name":"x","expiresInDays":366}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should include("365")
      }
      tokenCount() shouldBe 0
    }
  }

  "ApiTokenService with a PAT caller" should {

    "write no audit event and no row for a create or a revoke" in {
      cleanDb()
      val ec           = typedSystem.executionContext
      val auditRepo    = new AuditEventRepository(ctx)(ec)
      val pipelineRepo = new PipelineRepository(ctx, new DataSourceRepository(ctx)(ec))(ec)
      val service      = new ApiTokenService(apiTokenRepo, pipelineRepo, new AuditService(auditRepo)(ec))(ec)
      val patUser      = AuthenticatedUser(UserId(userIdA), tokenId = Some(ApiTokenId(UUID.randomUUID().toString)))
      val sessionUser  = AuthenticatedUser(UserId(userIdA))

      val created = Await.result(service.create(CreateApiTokenRequest("x", None, None), patUser, None), 10.seconds)
      created.left.map(_.getClass) shouldBe Left(classOf[ServiceError.Forbidden])

      // HEL-1716 D6: a create inserts only while the calling session row still exists.
      await(ctx.withSystemContext(
        sqlu"INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at) VALUES ('only-spec-session', $userIdA::uuid, now(), now() + interval '1 day')"
      ))
      val minted = Await.result(service.create(CreateApiTokenRequest("real", None, None), sessionUser, Some("only-spec-session")), 10.seconds)
      val id     = minted.toOption.get.id
      // The session-side create audits fire-and-forget: poll until exactly its one row has landed.
      eventually(timeout(5.seconds), interval(25.millis)) { auditCount("token.create") shouldBe 1 }
      val auditBefore = auditCount("%")

      val revoked = Await.result(service.revoke(ApiTokenId(id), patUser), 10.seconds)
      revoked.left.map(_.getClass) shouldBe Left(classOf[ServiceError.Forbidden])

      tokenCount() shouldBe 1
      auditCount("%") shouldBe auditBefore
      auditCount("token.revoke") shouldBe 0
      await(ctx.withSystemContext(
        sql"SELECT COUNT(*) FROM audit_events WHERE action = 'token.create' AND actor_token_id IS NOT NULL".as[Int].head
      )) shouldBe 0
    }
  }
}
