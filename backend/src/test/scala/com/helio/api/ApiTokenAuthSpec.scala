package com.helio.api

import com.helio.api.http.AuthDirectives
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.services.auth.ApiTokenService
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.RlsTestRoleGrants
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt

/** End-to-end coverage for Personal Access Token auth (HEL-148 Phase 1).
 *
 *  The PAT ↔ RLS interaction is the risk this spec exists to pin down, so —
 *  unlike most route specs — it runs the app pool as a genuinely
 *  non-BYPASSRLS role (`helio_app_test`, mirroring RlsOwnerTablesSpec).
 *  A policy bug that the dev superuser connection would mask fails here:
 *  every dashboard visibility assertion below is enforced by real V36
 *  policies evaluating the `app.current_user_id` context that the
 *  PAT-resolved user sets.
 *
 *  Invariants proven:
 *  - a valid PAT authenticates every existing authenticated route and sees
 *    exactly the owner's rows (session-auth parity under real RLS);
 *  - revoked and expired PATs 401 with the standard error shape;
 *  - only the SHA-256 hash is persisted; list responses never leak it;
 *  - token list/revoke are owner-scoped (cross-user revoke 404s). */
class ApiTokenAuthSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with ApiTokenAuthSupport {

  "POST /api/tokens" should {

    "return the raw token once and persist only its SHA-256 hash" in {
      cleanDb()
      // expiresInDays deliberately absent: spray-json reads the missing
      // optional field as None, which HEL-1858 turns into the 90-day default.
      val (id, raw) = createPat(sessionA, "fable-mcp")

      raw should fullyMatch regex "helio_pat_[0-9a-f]{64}"

      val (storedHash, expiryDays) = await(ctx.withSystemContext(
        sql"SELECT token_hash, EXTRACT(EPOCH FROM (expires_at - created_at)) / 86400 FROM api_tokens WHERE id = $id::uuid"
          .as[(String, Double)].head
      ))
      storedHash shouldBe ApiTokenService.sha256Hex(raw)
      storedHash should not be raw
      expiryDays shouldBe ApiTokenService.DefaultExpiryDays.toDouble +- 0.001

      // The raw token exists nowhere in the database.
      val rawHits = await(ctx.withSystemContext(
        sql"SELECT COUNT(*) FROM api_tokens WHERE token_hash = $raw OR name = $raw".as[Int].head
      ))
      rawHits shouldBe 0
    }

    "set expires_at when expiresInDays is provided" in {
      cleanDb()
      Post("/api/tokens", jsonEntity("""{"name":"short-lived","expiresInDays":7}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[String].parseJson.asJsObject.fields.keySet should contain("expiresAt")
      }
    }

    "reject a blank name" in {
      cleanDb()
      Post("/api/tokens", jsonEntity("""{"name":"   "}""")).addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "reject a non-positive expiresInDays" in {
      cleanDb()
      Post("/api/tokens", jsonEntity("""{"name":"x","expiresInDays":0}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "require authentication" in {
      cleanDb()
      Post("/api/tokens", jsonEntity("""{"name":"x"}""")) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }
  }

  "PAT authentication" should {

    "authenticate an existing route and see exactly the owner's rows under real RLS" in {
      cleanDb()
      createDashboard(sessionA, "dash-a")
      createDashboard(sessionB, "dash-b")

      val (_, rawA) = createPat(sessionA, "agent-a")
      dashboardNames(rawA) shouldBe Set("dash-a")
    }

    "resolve a second user's PAT to that user's rows, never another's" in {
      cleanDb()
      createDashboard(sessionA, "dash-a")
      createDashboard(sessionB, "dash-b")

      val (_, rawB) = createPat(sessionB, "agent-b")
      dashboardNames(rawB) shouldBe Set("dash-b")
    }

    "return 401 with the standard error shape for a revoked PAT" in {
      cleanDb()
      val (id, raw) = createPat(sessionA, "to-revoke")
      dashboardNames(raw) shouldBe Set.empty // valid before revocation

      Delete(s"/api/tokens/$id").addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.NoContent
      }

      Get("/api/dashboards").addHeader(bearer(raw)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
        responseAs[String].parseJson.asJsObject.fields("message").convertTo[String] shouldBe "Unauthorized"
      }
    }

    "return 401 for an expired PAT" in {
      cleanDb()
      val (id, raw) = createPat(sessionA, "expiring", Some("""{"name":"expiring","expiresInDays":1}"""))
      dashboardNames(raw) shouldBe Set.empty // valid while unexpired

      await(ctx.withSystemContext(
        sqlu"UPDATE api_tokens SET expires_at = now() - interval '1 day' WHERE id = $id::uuid"
      ))

      Get("/api/dashboards").addHeader(bearer(raw)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "return 401 for bearer values that are neither sessions nor known PATs" in {
      cleanDb()
      Get("/api/dashboards").addHeader(bearer("helio_pat_" + "0" * 64)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
      Get("/api/dashboards").addHeader(bearer("not-a-credential")) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }

    "record last_used_at when a PAT authenticates" in {
      cleanDb()
      val (id, raw) = createPat(sessionA, "tracked")
      dashboardNames(raw) shouldBe Set.empty

      // touchLastUsed is fire-and-forget; poll briefly for the write to land.
      val deadline = System.currentTimeMillis() + 5000
      var lastUsed: Option[String] = None
      while (lastUsed.isEmpty && System.currentTimeMillis() < deadline) {
        lastUsed = await(ctx.withSystemContext(
          sql"SELECT last_used_at::text FROM api_tokens WHERE id = $id::uuid"
            .as[Option[String]].head
        ))
        if (lastUsed.isEmpty) Thread.sleep(50)
      }
      lastUsed should not be empty
    }
  }

  "GET /api/tokens" should {

    "list only the caller's tokens and never expose the hash or raw token" in {
      cleanDb()
      val (_, rawA) = createPat(sessionA, "mine")
      createPat(sessionB, "theirs")

      Get("/api/tokens").addHeader(sessionCookie(sessionA)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val body   = responseAs[String]
        val tokens = body.parseJson.convertTo[Vector[JsValue]].map(_.asJsObject.fields)
        tokens.map(_("name").convertTo[String]) shouldBe Vector("mine")
        body should not include rawA
        body should not include ApiTokenService.sha256Hex(rawA)
        tokens.foreach(_.keySet should not contain "token")
      }
    }

    "be reachable with PAT auth itself" in {
      cleanDb()
      val (_, raw) = createPat(sessionA, "self-service")
      Get("/api/tokens").addHeader(bearer(raw)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  "DELETE /api/tokens/:id" should {

    "return 404 for another user's token and leave it valid" in {
      cleanDb()
      val (id, raw) = createPat(sessionA, "coveted")

      Delete(s"/api/tokens/$id").addHeader(sessionCookie(sessionB)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }

      dashboardNames(raw) shouldBe Set.empty // still authenticates
    }
  }

  "POST /api/tokens (scoped, HEL-369)" should {

    "mint a scoped token and surface scopedPipelineIds via GET /api/tokens" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdA)
      val (_, raw) = createPat(sessionA, "helio-news", Some(s"""{"name":"helio-news","scopedPipelineIds":["$pid"]}"""))
      raw should fullyMatch regex "helio_pat_[0-9a-f]{64}"

      Get("/api/tokens").addHeader(sessionCookie(sessionA)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val tokens = responseAs[String].parseJson.convertTo[Vector[JsValue]].map(_.asJsObject.fields)
        tokens.head("scopedPipelineIds").convertTo[Vector[String]] shouldBe Vector(pid)
      }
    }

    "reject scoping to a pipeline the caller neither owns nor has any access to" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdB) // owned by B; A has no grant at all
      Post("/api/tokens", jsonEntity(s"""{"name":"x","scopedPipelineIds":["$pid"]}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "reject scoping to a pipeline the caller only has viewer access to" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdB)
      grantPipelinePermission(sessionB, pid, userIdA, "viewer")
      Post("/api/tokens", jsonEntity(s"""{"name":"x","scopedPipelineIds":["$pid"]}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "allow scoping to a pipeline the caller has editor access to" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdB)
      grantPipelinePermission(sessionB, pid, userIdA, "editor")
      Post("/api/tokens", jsonEntity(s"""{"name":"x","scopedPipelineIds":["$pid"]}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
    }

    "reject an empty scopedPipelineIds array" in {
      cleanDb()
      Post("/api/tokens", jsonEntity("""{"name":"x","scopedPipelineIds":[]}"""))
        .addHeader(sessionCookie(sessionA)).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "Scoped-token confinement (HEL-369 design.md Decision 2)" should {

    "reject a scoped token on GET /api/dashboards (an unrelated authenticated route) with 403" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdA)
      createDashboard(sessionA, "dash-a")
      val (_, rawScoped) = createPat(sessionA, "scoped", Some(s"""{"name":"scoped","scopedPipelineIds":["$pid"]}"""))

      Get("/api/dashboards").addHeader(bearer(rawScoped)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }

    // This is the specific bypass the round-1 design-gate skeptic found: a
    // round-1 design applied the confinement only inside the `authenticate`
    // branch, leaving `optionalAuthenticate`'s identical token-resolution
    // chain free to resolve a scoped token to full owner-level access on
    // this exact route family. See design.md Decision 2 / AuthDirectives.
    // confineScopedToken and tasks.md 8.2.
    "REQUIRED REGRESSION: reject a scoped token on GET /api/dashboards/:id/panels (the optional-auth/public " +
      "route) even against a dashboard its own owner legitimately owns" in {
      cleanDb()
      // Scoped to a pipeline entirely unrelated to the dashboard under test —
      // proves the confinement, not the pipeline allow-list, is what blocks this.
      val unrelatedPid = seedPipelineOwnedBy(userIdA)
      val dashId = createDashboardReturningId(sessionA, "dash-a")
      val (_, rawScoped) = createPat(sessionA, "scoped", Some(s"""{"name":"scoped","scopedPipelineIds":["$unrelatedPid"]}"""))

      Get(s"/api/dashboards/$dashId/panels").addHeader(bearer(rawScoped)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }

    "leave an unscoped PAT fully authorized on GET /api/dashboards/:id/panels (parity, unaffected by this change)" in {
      cleanDb()
      val dashId = createDashboardReturningId(sessionA, "dash-a")
      val (_, rawUnscoped) = createPat(sessionA, "unscoped")

      Get(s"/api/dashboards/$dashId/panels").addHeader(bearer(rawUnscoped)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    "prefer the session cookie over a simultaneously-attached scoped-PAT header (the chokepoint doesn't interfere)" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdA)
      createDashboard(sessionA, "dash-a")
      val (_, rawScoped) = createPat(sessionA, "scoped", Some(s"""{"name":"scoped","scopedPipelineIds":["$pid"]}"""))

      Get("/api/dashboards").addHeader(sessionCookie(sessionA)).addHeader(bearer(rawScoped)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }

    // HEL-371 tasks.md 4.7 / design.md D6: GET /api/workspace/context's first
    // unmatched path segment is "workspace", not "hooks" — the same
    // pre-existing confineScopedToken chokepoint that rejects
    // GET /api/dashboards above rejects this route too, with no new code
    // needed in WorkspaceRoutes/WorkspaceContextService.
    "reject a scoped token on GET /api/workspace/context with 403" in {
      cleanDb()
      val pid = seedPipelineOwnedBy(userIdA)
      val (_, rawScoped) = createPat(sessionA, "scoped", Some(s"""{"name":"scoped","scopedPipelineIds":["$pid"]}"""))

      Get("/api/workspace/context").addHeader(bearer(rawScoped)) ~> routes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }

    "leave an unscoped PAT fully authorized on GET /api/workspace/context, returning 200" in {
      cleanDb()
      val (_, rawUnscoped) = createPat(sessionA, "unscoped")

      Get("/api/workspace/context").addHeader(bearer(rawUnscoped)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }
}
