package com.helio.services.auth

import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.api.http.RequestValidation
import com.helio.api.protocols.auth.{ApiTokenResponse, CreateApiTokenRequest, CreateApiTokenResponse}
import com.helio.domain.model.{ApiToken, ApiTokenId, AuditSource, AuthenticatedUser, PipelineId}
import com.helio.infrastructure.persistence.auth.ApiTokenRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.crypto.TokenHashing
import spray.json.JsObject

import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** Security-critical service: mints, lists, and revokes Personal Access
 *  Tokens (HEL-148 Phase 1).
 *
 *  Invariants:
 *  - The raw `helio_pat_<64 hex>` credential exists only in the
 *    [[CreateApiTokenResponse]] of the creating request. It is never
 *    persisted, never logged, and never readable again.
 *  - Only the SHA-256 hex of the raw token is stored; lookups at
 *    authentication time compare hashes (see AuthDirectives).
 *
 *  `pipelineRepo` (HEL-369) is only consulted when `scopedPipelineIds` is
 *  present on the create request, to enforce the mint-time invariant that a
 *  scoped token can only ever name pipelines the caller could actually
 *  trigger a run on (owner, or editor grantee -- NOT a viewer grantee, who
 *  can never trigger a run per `PipelineRunService.submit`'s own check;
 *  see design.md Decision 1). */
final class ApiTokenService(
    apiTokenRepo: ApiTokenRepository,
    pipelineRepo: PipelineRepository,
    // HEL-477: nullable-optional wiring mirrors this ticket's other DI.
    auditService: AuditService = null
)(implicit ec: ExecutionContext) {

  import ApiTokenService._

  private def audit(action: String, resourceId: Option[String], user: AuthenticatedUser): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "api_token", resourceId, JsObject.empty)

  def create(
      rawRequest: CreateApiTokenRequest,
      user: AuthenticatedUser,
      sessionTokenHash: Option[String]
  ): Future[Either[ServiceError, CreateApiTokenResponse]] =
    if (user.tokenId.isDefined) Future.successful(Left(ServiceError.Forbidden(SessionRequiredMessage)))
    else RequestValidation.validateCreateApiTokenRequest(rawRequest) match {
      case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
      case Right(req) =>
        validateScope(req.scopedPipelineIds, user).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_) =>
            val now      = Instant.now()
            val rawToken = generateRawToken()
            val token = ApiToken(
              id                = ApiTokenId(UUID.randomUUID().toString),
              userId            = user.id,
              tokenHash         = sha256Hex(rawToken),
              name              = req.name.trim,
              createdAt         = now,
              lastUsedAt        = None,
              expiresAt         = Some(now.plus(req.expiresInDays.getOrElse(DefaultExpiryDays).toLong, ChronoUnit.DAYS)),
              scopedPipelineIds = req.scopedPipelineIds.map(_.toSet)
            )
            // HEL-1716 D6: the insert is guarded by the calling session still existing at that moment (a password reset ends it).
            // A refused create answers 401 "Unauthorized" and writes neither a token nor a `token.create` audit row.
            val inserted = sessionTokenHash.fold(Future.successful(Option.empty[ApiToken]))(apiTokenRepo.createIfSessionAlive(token, _))
            inserted.map {
              case None => Left(ServiceError.Unauthorized("Unauthorized"))
              case Some(created) =>
                audit("token.create", Some(created.id.value), user)
                Right(
                  CreateApiTokenResponse(
                    id        = created.id.value,
                    name      = created.name,
                    token     = rawToken,
                    createdAt = created.createdAt.toString,
                    expiresAt = created.expiresAt.map(_.toString)
                  )
                )
            }
        }
    }

  /** Sequential, short-circuiting: the first pipeline id the caller cannot
   *  edit fails the whole request with a `BadRequest` naming it. Owner check
   *  first (the common case, one query), editor-grant check only if not
   *  owner. */
  private def validateScope(scopedPipelineIds: Option[Seq[String]], user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    scopedPipelineIds match {
      case None => Future.successful(Right(()))
      case Some(ids) =>
        ids.foldLeft(Future.successful[Either[ServiceError, Unit]](Right(()))) { (accF, rawId) =>
          accF.flatMap {
            case left @ Left(_) => Future.successful(left)
            case Right(_) =>
              val pipelineId = PipelineId(rawId)
              pipelineRepo.findByIdOwned(pipelineId, user).flatMap {
                case Some(_) => Future.successful(Right(()))
                case None =>
                  pipelineRepo.findGrantRole(pipelineId, user).map {
                    case Some("editor") => Right(())
                    case _ => Left(ServiceError.BadRequest(
                      s"scopedPipelineIds: pipeline '$rawId' not found or caller lacks editor access"
                    ))
                  }
              }
          }
        }
    }

  def list(user: AuthenticatedUser): Future[Either[ServiceError, Seq[ApiTokenResponse]]] =
    apiTokenRepo.list(user).map(tokens => Right(tokens.map(ApiTokenResponse.fromDomain)))

  /** Existence-not-leaked: unknown and cross-user ids both map to 404. */
  def revoke(id: ApiTokenId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (user.tokenId.isDefined) Future.successful(Left(ServiceError.Forbidden(SessionRequiredMessage)))
    else apiTokenRepo.revoke(id, user).map {
      case true  =>
        audit("token.revoke", Some(id.value), user)
        Right(())
      case false => Left(ServiceError.NotFound("Token not found"))
    }
}

object ApiTokenService {

  /** Raw-token namespace prefix. AuthDirectives uses it to skip the PAT
   *  lookup for bearer values that cannot be PATs. */
  val TokenPrefix: String = "helio_pat_"

  /** HEL-1858: a token created without `expiresInDays` lives this long. */
  val DefaultExpiryDays: Int = 90

  /** HEL-1858: the largest `expiresInDays` a create accepts (a larger value is a 400, never clamped). */
  val MaxExpiryDays: Int = 365

  /** HEL-1858: creating or revoking a token takes a session; a PAT caller (`tokenId` defined) gets this 403. */
  val SessionRequiredMessage: String = "Creating or revoking API tokens requires signing in"

  private val rng = new SecureRandom()

  /** `helio_pat_` + 32-byte hex (64 chars) — same entropy as session tokens. */
  def generateRawToken(): String = {
    val bytes = new Array[Byte](32)
    rng.nextBytes(bytes)
    TokenPrefix + bytes.map("%02x".format(_)).mkString
  }

  /** SHA-256 hex of the full raw token (prefix included). Delegates to the
   *  shared [[TokenHashing]] helper (HEL-288) so `AuthDirectives`'s existing
   *  `ApiTokenService.sha256Hex` call site needs no change. */
  def sha256Hex(raw: String): String = TokenHashing.sha256Hex(raw)
}
