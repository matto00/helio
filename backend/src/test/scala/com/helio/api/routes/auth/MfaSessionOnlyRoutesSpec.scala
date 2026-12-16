package com.helio.api.routes.auth

import com.helio.api._
import com.helio.domain.model.{ApiTokenId, AuthenticatedUser, UserId}
import com.helio.services.ServiceError
import com.helio.services.auth.{EmailVerificationStates, MfaService}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-1995: the authenticated `/api/auth/mfa` routes take a session; a Personal Access Token is refused with 403 and
 *  nothing is read or written (no `user_mfa` / `mfa_backup_codes` change, no replay-step advance, no backup code consumed,
 *  no audit event). Every request goes through the full `ApiRoutes` tree with a really minted PAT, and each case compares a
 *  before/after database snapshot of the caller's MFA rows and audit events. The public `verify` route is out of scope. */
class MfaSessionOnlyRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with MfaApiRoutesSupport {

  private val RefusalMessage = "Managing MFA requires signing in"

  private def userIdOf(email: String): String =
    await(db.run(sql"SELECT id::text FROM users WHERE email = $email".as[String].head))

  /** Everything a refused call must leave untouched, as text rows: the MFA row, the backup codes and the audit events. */
  private def snapshot(userId: String): Vector[String] = {
    Thread.sleep(300) // audit writes are fire-and-forget; let any setup events land before comparing
    await(db.run(sql"SELECT 'mfa:' || m::text FROM user_mfa m WHERE m.user_id::text = $userId ORDER BY 1".as[String])).toVector ++
      await(db.run(sql"SELECT 'codes:' || c::text FROM mfa_backup_codes c WHERE c.user_id::text = $userId ORDER BY 1".as[String])) ++
      await(db.run(sql"SELECT 'audit:' || a::text FROM audit_events a WHERE a.actor_user_id::text = $userId ORDER BY 1".as[String]))
  }

  private def mintPat(session: String, body: String = """{"name":"mfa-pat"}"""): String =
    Post("/api/tokens", HttpEntity(ContentTypes.`application/json`, body)) ~> authedRoutes(session) ~> check {
      status shouldBe StatusCodes.Created
      responseAs[String].parseJson.asJsObject.fields("token").convertTo[String]
    }

  private def asPat(req: HttpRequest, pat: String): HttpRequest = req.addHeader(Authorization(OAuth2BearerToken(pat)))

  private def json(body: String) = HttpEntity(ContentTypes.`application/json`, body)

  private def shouldBeRefused(req: HttpRequest, pat: String): Unit =
    asPat(req, pat) ~> apiRoutes ~> check {
      status shouldBe StatusCodes.Forbidden
      responseAs[String].parseJson.asJsObject.fields("message") shouldBe JsString(RefusalMessage)
    }

  /** Registers a user, optionally with MFA enabled; returns (session, userId, secret, backupCodes, pat). */
  private def fixture(email: String, enabled: Boolean): (String, String, String, Vector[String], String) = {
    val session           = registerAndLogin(email)
    val (secret, codes)   = if (enabled) enableMfa(session) else ("", Vector.empty[String])
    (session, userIdOf(email), secret, codes, mintPat(session))
  }

  private def pendingFixture(email: String): (String, String, String, String) = {
    val session = registerAndLogin(email)
    var secret  = ""
    Post("/api/auth/mfa/enroll") ~> authedRoutes(session) ~> check {
      status shouldBe StatusCodes.OK
      secret = responseAs[MfaEnrollResponse].secret
    }
    (session, userIdOf(email), secret, mintPat(session))
  }

  "A PAT on the authenticated MFA routes" should {

    "be refused on disable with a valid current TOTP, and change nothing" in {
      cleanDb()
      val (_, uid, secret, _, pat) = fixture("mfa-pat-disable-totp@helio.test", enabled = true)
      val before                   = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/disable", MfaReauthRequest(totpCodeFor(secret))), pat)
      snapshot(uid) shouldBe before
    }

    "be refused on disable with a valid unused backup code, and consume nothing" in {
      cleanDb()
      val (_, uid, _, codes, pat) = fixture("mfa-pat-disable-backup@helio.test", enabled = true)
      val before                  = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/disable", MfaReauthRequest(codes.head)), pat)
      snapshot(uid) shouldBe before
    }

    "be refused on backup-codes/regenerate with a valid TOTP, and change nothing" in {
      cleanDb()
      val (_, uid, secret, _, pat) = fixture("mfa-pat-regen-totp@helio.test", enabled = true)
      val before                   = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/backup-codes/regenerate", MfaReauthRequest(totpCodeFor(secret))), pat)
      snapshot(uid) shouldBe before
    }

    "be refused on backup-codes/regenerate with a valid backup code, and consume nothing" in {
      cleanDb()
      val (_, uid, _, codes, pat) = fixture("mfa-pat-regen-backup@helio.test", enabled = true)
      val before                  = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/backup-codes/regenerate", MfaReauthRequest(codes.head)), pat)
      snapshot(uid) shouldBe before
    }

    "be refused on enroll/confirm with a valid code for the pending secret, and leave it unconfirmed" in {
      cleanDb()
      val (_, uid, secret, pat) = pendingFixture("mfa-pat-confirm@helio.test")
      val before                = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/enroll/confirm", MfaConfirmRequest(totpCodeFor(secret))), pat)
      snapshot(uid) shouldBe before
      await(db.run(sql"SELECT enabled FROM user_mfa WHERE user_id::text = $uid".as[Boolean].head)) shouldBe false
    }

    "be refused on enroll for an un-enrolled user, and create no pending secret" in {
      cleanDb()
      val (_, uid, _, _, pat) = fixture("mfa-pat-enroll@helio.test", enabled = false)
      val before              = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/enroll"), pat)
      snapshot(uid) shouldBe before
      before.filter(_.startsWith("mfa:")) shouldBe empty
    }

    "be refused on enroll for an enabled user (not the 409 a session gets), and rotate nothing" in {
      cleanDb()
      val (_, uid, _, _, pat) = fixture("mfa-pat-enroll-enabled@helio.test", enabled = true)
      val before              = snapshot(uid)
      shouldBeRefused(Post("/api/auth/mfa/enroll"), pat)
      snapshot(uid) shouldBe before
    }

    "be refused on status, for an un-enrolled and for an enabled user alike" in {
      cleanDb()
      val (_, uidA, _, _, patA) = fixture("mfa-pat-status-a@helio.test", enabled = false)
      val (_, uidB, _, _, patB) = fixture("mfa-pat-status-b@helio.test", enabled = true)
      val (beforeA, beforeB)    = (snapshot(uidA), snapshot(uidB))
      shouldBeRefused(Get("/api/auth/mfa"), patA)
      shouldBeRefused(Get("/api/auth/mfa"), patB)
      shouldBeRefused(Get("/api/auth/mfa/"), patB)
      snapshot(uidA) shouldBe beforeA
      snapshot(uidB) shouldBe beforeB
    }

    "be refused before the body is parsed, so a malformed body is 403 not 400" in {
      cleanDb()
      val (_, uid, _, _, pat) = fixture("mfa-pat-malformed@helio.test", enabled = true)
      val before              = snapshot(uid)
      Seq("/api/auth/mfa/enroll/confirm", "/api/auth/mfa/backup-codes/regenerate", "/api/auth/mfa/disable").foreach { uri =>
        shouldBeRefused(Post(uri, json("{not json")), pat)
        shouldBeRefused(Post(uri, json("""{"wrong":"shape"}""")), pat)
      }
      snapshot(uid) shouldBe before
    }

    "keep the method directive: a wrong method on a matched path is rejected as before" in {
      cleanDb()
      val (_, _, _, _, pat) = fixture("mfa-pat-method@helio.test", enabled = true)
      asPat(Get("/api/auth/mfa/disable"), pat) ~> Route.seal(apiRoutes) ~> check {
        status shouldBe StatusCodes.MethodNotAllowed
      }
    }

    "stay 403 for a scoped PAT on disable (refused earlier by the scope check), changing nothing" in {
      cleanDb()
      val (session, uid, secret, _, _) = fixture("mfa-pat-scoped@helio.test", enabled = true)
      val pipelineId                   = UUID.randomUUID().toString
      val sourceId                     = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($sourceId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $uid::uuid, now(), now())""",
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipelineId, 'pipe', $uid::uuid, now(), now())""",
        sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipelineId, $pipelineId, $sourceId, 0)"""
      )))
      val scoped                      = mintPat(session, s"""{"name":"scoped","scopedPipelineIds":["$pipelineId"]}""")
      val before                       = snapshot(uid)
      asPat(Post("/api/auth/mfa/disable", MfaReauthRequest(totpCodeFor(secret))), scoped) ~> apiRoutes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
      snapshot(uid) shouldBe before
    }
  }

  "A session on the authenticated MFA routes" should {

    "behave exactly as before: status, regenerate and disable all succeed" in {
      cleanDb()
      val session = registerAndLogin("mfa-session-parity@helio.test")
      var secret  = ""
      Get("/api/auth/mfa") ~> authedRoutes(session) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[MfaStatusResponse].enabled shouldBe false
      }
      Post("/api/auth/mfa/enroll") ~> authedRoutes(session) ~> check {
        status shouldBe StatusCodes.OK
        secret = responseAs[MfaEnrollResponse].secret
      }
      Post("/api/auth/mfa/enroll/confirm", MfaConfirmRequest(totpCodeFor(secret))) ~> authedRoutes(session) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(db.run(sqlu"UPDATE user_mfa SET last_used_step = -1"))
      Post("/api/auth/mfa/enroll") ~> authedRoutes(session) ~> check { status shouldBe StatusCodes.Conflict }
      Post("/api/auth/mfa/backup-codes/regenerate", MfaReauthRequest(totpCodeFor(secret))) ~> authedRoutes(session) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(db.run(sqlu"UPDATE user_mfa SET last_used_step = -1"))
      Post("/api/auth/mfa/disable", MfaReauthRequest(totpCodeFor(secret))) ~> authedRoutes(session) ~> check {
        status shouldBe StatusCodes.NoContent
      }
    }
  }

  "MfaService with a PAT caller" should {

    "refuse every method with Forbidden and touch no row, even given a valid code" in {
      cleanDb()
      val (_, uid, secret, codes, _) = fixture("mfa-pat-service@helio.test", enabled = true)
      val service                    = new MfaService(mfaRepo, userRepo, emailVerification = EmailVerificationStates.NotTracked)(typedSystem.executionContext)
      val patUser                    = AuthenticatedUser(UserId(uid), tokenId = Some(ApiTokenId(UUID.randomUUID().toString)))
      val before                     = snapshot(uid)

      def isForbidden[A](r: Either[ServiceError, A]): Boolean =
        r.left.toOption.exists(_.isInstanceOf[ServiceError.Forbidden])

      isForbidden(await(service.status(patUser))) shouldBe true
      isForbidden(await(service.startEnrollment(patUser))) shouldBe true
      isForbidden(await(service.confirmEnrollment(MfaConfirmRequest(totpCodeFor(secret)), patUser))) shouldBe true
      isForbidden(await(service.regenerateBackupCodes(MfaReauthRequest(codes.head), patUser))) shouldBe true
      isForbidden(await(service.disable(MfaReauthRequest(totpCodeFor(secret)), patUser))) shouldBe true
      snapshot(uid) shouldBe before
    }
  }
}
