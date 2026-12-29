package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateConnectorRequest, UpdateConnectorRequest}
import com.helio.domain.connectors.{AuthorizationCodeRules, ClientCredentialsRules, ConnectorAuthShape, ConnectorBrand, ConnectorBrandRegistry, ConnectorHeaders, GoogleSheetsApi, SignInRules}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model._
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import com.helio.infrastructure.persistence.sources.{ConnectorHasDependents, ConnectorMoveByToken, ConnectorMoveNeedsCredential, ConnectorMovePending, ConnectorRepository, ConnectorRotationByToken, ConnectorRotationNotFound, ConnectorRotationPending, ConnectorRotationRowChanged, ConnectorUpdateNotFound, ConnectorUpdateRefusal}
import com.helio.services.ServiceError
import spray.json._

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Business logic for `/api/connectors` (HEL-821). Thin, mirrors
 *  `AlertRuleService`'s shape -- validation + ACL dispatch, everything else
 *  in [[ConnectorRepository]]. Never calls
 *  `ConnectorCredentialRepository.decryptForUse` -- that path is reached
 *  only by the AC5 outbound-auth integration test (design.md Decision 6a). */
final class ConnectorEntityService(
    connectorRepo: ConnectorRepository,
    dependentCount: ConnectorId => Future[Int] = _ => Future.successful(0),
    // HEL-879 design.md Decision 4/5: same injected seam as
    // `RestApiConnectorDriver`, wired separately -- this class is
    // constructed in `ApiRoutes` (unlike the driver), so its real defaults
    // are wired there alongside the existing `dataSourceUrl*` params.
    // Non-authoritative (Decision 4): a host resolving publicly at
    // create/update time can resolve internally later, so this only stops a
    // hostile value at write time -- the fetch-time guard in the driver is
    // what's actually authoritative.
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    // HEL-504 D3: the one base URL a Google Sheets Connector may carry (the same value the driver pins its reads to).
    sheetsBaseUrl: String = GoogleSheetsApi.BaseUrl,
    // HEL-514 D1: the brands a connector's `config.brand` may name (a spec injects its own).
    brands: Vector[ConnectorBrand] = ConnectorBrandRegistry.all,
    // HEL-2216 D4: a Google Sheets connector create (and a config/baseUrl update) is refused with 403 FEATURE_OFF while the flag is off for the
    // caller. The default is closed (Sheets off), the shipped state; `ApiRoutes` passes the process's gate.
    featureGate: FeatureGate = FeatureGate.Closed,
    // HEL-595: the URL schemes a client-credentials Connector may use; `https` only, except in a spec with a loopback fake.
    oauthSchemes: Set[String] = ClientCredentialsRules.HttpsOnly,
    // HEL-595: drops this instance's cached token and secret for a Connector once a write that replaces or removes its secret commits.
    forgetSignIn: ConnectorId => Unit = _ => (),
    // HEL-2275: whether this server has the public addresses an authorization-code sign-in needs.
    signInAvailable: Boolean = false
)(implicit ec: ExecutionContext) {

  private val signIn = new SignInConnectorOps(connectorRepo, brands, oauthSchemes, checkCreateTimeEgress, signInAvailable)

  private val PendingRotationMessage = "This Connector is pending completion; use the completion link to bind its credential, not rotation"

  /** Returns `(Connector, dependentCount)` pairs -- HEL-824 design.md Decision 1b. Deliberately
   *  returns domain/primitive types only, never `ConnectorMeta`/the protocol layer (skeptic
   *  design-round-2 non-blocking note 1); `ConnectorEntityRoutes` maps each pair to
   *  `ConnectorMeta.fromDomain` at its own call sites. */
  def findAll(user: AuthenticatedUser): Future[Vector[(Connector, Int)]] =
    connectorRepo.findAll(user).flatMap { connectors =>
      Future.sequence(connectors.map(c => dependentCount(c.id).map(n => (c, n))))
    }

  def findById(id: ConnectorId, user: AuthenticatedUser): Future[Either[ServiceError, (Connector, Int)]] =
    connectorRepo.findByIdOwned(id, user).flatMap {
      case Some(c) => dependentCount(c.id).map(n => Right((c, n)))
      case None    => Future.successful(Left(ServiceError.NotFound("Connector not found")))
    }

  /** HEL-2216 D4.3: the flag check runs first, before validation or any write. */
  private def requireSheetsOn(sheets: Boolean, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (!sheets) Future.successful(Right(()))
    else featureGate.require(FeatureFlags.GoogleSheets, user.id, AuthRefusal.GoogleSheetsOff)

  def create(req: CreateConnectorRequest, user: AuthenticatedUser): Future[Either[ServiceError, Connector]] =
    requireSheetsOn(Try(GoogleSheetsConnectorRules.isSheets(req.config.getOrElse(JsObject.empty).asJsObject)).getOrElse(false), user).flatMap {
      case Left(refusal) => Future.successful(Left(refusal))
      case Right(())     => createChecked(req, user)
    }

  private def createChecked(req: CreateConnectorRequest, user: AuthenticatedUser): Future[Either[ServiceError, Connector]] = {
    val name       = req.name.trim
    val kind       = req.kind.trim
    val baseUrl    = req.baseUrl.trim
    val cred       = req.credential
    val rawConfig  = req.config.getOrElse(JsObject.empty).asJsObject
    // HEL-1717 D1/D2: `config.defaultHeaders` is validated (and its values trimmed) before anything is written.
    // HEL-514 D1: then `config.brand` (known, of this kind, with its OAuth provider); a generic brand id is dropped, not stored.
    val validatedConfig = ConnectorHeaders.validate(rawConfig).flatMap(ConnectorBrandRules(kind, _, brands))
    val configJObj     = validatedConfig.getOrElse(rawConfig)
    // HEL-822 design.md Decision 6 revised (CR6): a no-auth Connector (authType = "none") is
    // allowed an explicitly-empty credential -- bearer/api_key still require a non-empty one.
    val authType = configJObj.fields.get("authType").collect { case JsString(t) => t }.getOrElse("")
    val oauthRules = GoogleSheetsConnectorRules.validate(kind, baseUrl, configJObj, cred.nonEmpty, sheetsBaseUrl)
    // HEL-595 D1: judged on the whole config, so an unknown key (a pasted secret) is refused, not stored.
    lazy val signInConfig =
      if (SignInRules.concerns(configJObj)) signIn.checkCreate(kind, baseUrl, configJObj, cred) else Right(configJObj)

    if (name.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("name is required")))
    else if (baseUrl.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("baseUrl is required")))
    else if (cred.isEmpty && authType != "none" && authType != "oauth2")
      Future.successful(Left(ServiceError.BadRequest("credential is required")))
    else if (validatedConfig.isLeft)
      Future.successful(Left(ServiceError.BadRequest(validatedConfig.left.getOrElse(""))))
    // HEL-504 D3: an `oauth2` connector takes no credential, only the google_sheets provider and only the Sheets base URL.
    else if (oauthRules.isLeft)
      Future.successful(Left(ServiceError.BadRequest(oauthRules.left.getOrElse(""))))
    else if (signInConfig.isLeft)
      Future.successful(Left(signInConfig.swap.getOrElse(ServiceError.BadRequest(""))))
    else
      // HEL-879 design.md Decision 4: egress-validate baseUrl AFTER the
      // non-empty check, BEFORE anything is persisted -- a refusal here
      // creates no row. HEL-879 cycle-3 fix: a merely-unresolvable host is
      // NOT refused here (see checkCreateTimeEgress) -- only a disallowed
      // address or a structurally bad URL/scheme is.
      checkCreateTimeEgress(baseUrl) match {
        case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
        case Right(()) =>
          DataSourceKind.parseKind(kind) match {
            case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
            case Right(validKind) =>
              // HEL-822 design.md Decision 1a revised (CR5): `implicit` is server-owned -- strip
              // any client-supplied value and set it explicitly (false: this is a direct,
              // user-initiated POST /api/connectors call, never the synthesis helper's own path).
              val configJson = withServerOwnedImplicit(signInConfig.getOrElse(configJObj), implicitFlag = false)
              connectorRepo
                .create(
                  ownerId             = user.id,
                  name                = name,
                  kind                = validKind,
                  baseUrl             = baseUrl,
                  config              = configJson,
                  credentialPlaintext = cred,
                  credentialName      = s"$name (Connector credential)"
                )
                .map(Right(_))
          }
      }
  }

  /** `PATCH`'s dependent count is resolved for real (not the `create` 0-default) -- a rename
   *  doesn't change dependents, but the row already had whatever count it had (task 1.2 note 2). */
  def update(id: ConnectorId, req: UpdateConnectorRequest, user: AuthenticatedUser): Future[Either[ServiceError, (Connector, Int)]] =
    // HEL-2216 D4.3: an edit that only changes stored metadata (the name) is always allowed; one that changes the config or the base URL of a
    // Sheets connector (or makes a connector one) goes through the flag first. Rows and the connector itself are kept either way.
    connectorRepo.findByIdOwned(id, user).flatMap { found =>
      val touchesSheets = (req.config.isDefined || req.baseUrl.isDefined) && (
        found.exists(c => Try(GoogleSheetsConnectorRules.isSheets(StoredJson.parse(c.config).asJsObject)).getOrElse(false)) ||
          req.config.exists(c => Try(GoogleSheetsConnectorRules.isSheets(c.asJsObject)).getOrElse(false))
      )
      requireSheetsOn(touchesSheets, user).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(())     => updateChecked(id, req, user)
      }
    }

  private def updateChecked(id: ConnectorId, req: UpdateConnectorRequest, user: AuthenticatedUser): Future[Either[ServiceError, (Connector, Int)]] =
    connectorRepo.findByIdOwned(id, user).flatMap {
      case None => Future.successful(Left(ServiceError.NotFound("Connector not found")))
      // HEL-595 D5: its own rules and checked write.
      case Some(existing) if signIn.handlesPatch(existing, req) =>
        signIn.patch(existing, req, user).flatMap { written =>
          // Changed to `none`: the secret went with it.
          if (written.exists(c => !SignInConnectorOps.isStored(c))) forgetSignIn(id)
          withDependents(written)
        }
      case Some(existing) =>
        val name    = req.name.map(_.trim).getOrElse(existing.name)
        val baseUrl = req.baseUrl.map(_.trim).getOrElse(existing.baseUrl)
        // HEL-822 design.md Decision 1a revised (CR5): `implicit` is server-owned -- a PATCH
        // can never flip it, regardless of what the client's config body carries. Preserve the
        // EXISTING row's `implicit` value (parsed from its own stored config), not a hardcoded
        // `false` -- a synthesized implicit Connector must stay `implicit: true` across updates.
        val existingImplicit = ConnectorAuthShape.parse(existing.config).`implicit`
        // HEL-1717 D1/D2: the replacement config's `defaultHeaders` is validated before any write.
        // HEL-514 D1: the stored brand rides along like `implicit` when the replacement omits it; one the request sends is validated as at create.
        val existingBrand = ConnectorAuthShape.parse(existing.config).brand
        val validatedConfig = req.config.map { c =>
          ConnectorHeaders
            .validate(c.asJsObject)
            .map(v => if (v.fields.contains("brand")) v else JsObject(v.fields ++ existingBrand.map("brand" -> JsString(_))))
            .flatMap(ConnectorBrandRules(existing.kind, _, brands))
        }
        val config = validatedConfig
          .map(v => withServerOwnedImplicit(v.getOrElse(JsObject.empty), existingImplicit))
          .getOrElse(existing.config)
        // HEL-504 D3: the rules apply to the MERGED connector (stored values overlaid by the patch), so a baseUrl-only patch is checked too. A
        // connector that is `oauth2` stays `oauth2`: switching it away would leave a credential-less connector sending an empty token.
        val merged         = Try(StoredJson.parse(config).asJsObject).getOrElse(JsObject.empty)
        val oauthRules     = GoogleSheetsConnectorRules.validate(existing.kind, baseUrl, merged, hasCredential = false, sheetsBaseUrl)
        val leavesOAuth    = Try(StoredJson.parse(existing.config).asJsObject).toOption.exists(GoogleSheetsConnectorRules.isOAuth2) && !GoogleSheetsConnectorRules.isOAuth2(merged)
        if (name.isEmpty)
          Future.successful(Left(ServiceError.BadRequest("name must not be empty")))
        else if (baseUrl.isEmpty)
          Future.successful(Left(ServiceError.BadRequest("baseUrl must not be empty")))
        else if (validatedConfig.exists(_.isLeft))
          Future.successful(Left(ServiceError.BadRequest(validatedConfig.flatMap(_.left.toOption).getOrElse(""))))
        else if (oauthRules.isLeft)
          Future.successful(Left(ServiceError.BadRequest(oauthRules.left.getOrElse(""))))
        else if (leavesOAuth)
          Future.successful(Left(ServiceError.BadRequest("An oauth2 connector cannot change its authType")))
        else
          // HEL-879 design.md Decision 4: same egress validation as create --
          // a refusal leaves the stored row unchanged. Same unresolvable-is-OK
          // relaxation as create (HEL-879 cycle-3 fix).
          checkCreateTimeEgress(baseUrl) match {
            case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
            case Right(()) =>
              // HEL-2228 / HEL-2274: whether this edit may move the Connector and whether a bound secret is retired are decided on the
              // locked row. Only the fields the request names are written, so an edit cannot restore a value it read earlier.
              connectorRepo
                .patch(id, req.name.map(_ => name), req.baseUrl.map(_ => baseUrl), req.config.map(_ => config), Instant.now(), user)
                .flatMap {
                  case Right(updated) => dependentCount(id).map(n => Right((updated, n)))
                  case Left(refusal)  => Future.successful(Left(updateRefusal(refusal)))
                }
          }
    }

  private def updateRefusal(refusal: ConnectorUpdateRefusal): ServiceError = refusal match {
    case ConnectorUpdateNotFound => ServiceError.NotFound("Connector not found")
    case ConnectorMovePending    =>
      ServiceError.BadRequest("This connector is waiting for its credential, so it cannot move to another address: delete it and create another")
    case ConnectorMoveByToken => ServiceError.Forbidden(TokenCannotMove)
    case ConnectorMoveNeedsCredential(storedOrigin) =>
      ServiceError.BadRequest(
        s"This connector's credential was entered for $storedOrigin. To move it to another address, enter the credential again: " +
          "PUT /api/connectors/:id/credential with credential and baseUrl"
      )
  }

  private val TokenCannotMove = SignInConnectorOps.TokenCannotMove

  /** Credential rotation (HEL-824 design.md Decision 1) -- stays thin, matching every other
   *  method in this class: validates the new value is non-empty, delegates straight to
   *  `connectorRepo.rotateCredential`, maps the result to `ServiceError`. No new
   *  `ConnectorCredentialRepository` dependency is added here -- `ConnectorRepository` already
   *  has one. */
  def rotateCredential(
      id: ConnectorId,
      newCredentialPlaintext: String,
      user: AuthenticatedUser,
      // HEL-2274: moves the Connector in the same transaction as the credential entered for the new address.
      newBaseUrl: Option[String] = None,
      // HEL-2274: the stored address the caller saw. A request names this, a new base URL, or both.
      expectedBaseUrl: Option[String] = None,
      // HEL-595 D5: for a client-credentials Connector only: the new sign-in settings, and the stored token URL the caller saw.
      newClientCredentials: Option[JsValue] = None,
      expectedTokenUrl: Option[String] = None,
      // HEL-2275: the same for an authorization-code Connector's settings.
      newAuthorizationCode: Option[JsValue] = None
  ): Future[Either[ServiceError, (Connector, Int)]] =
    if (newCredentialPlaintext.trim.isEmpty)
      Future.successful(Left(ServiceError.BadRequest("credential is required")))
    else
      // HEL-504 D3: an `oauth2` connector's token comes from the owner's Google grant, so a rotated credential would be silently ignored.
      connectorRepo.findByIdOwned(id, user).flatMap {
        case None => Future.successful(Left(ServiceError.NotFound("Connector not found")))
        case Some(c) if Try(StoredJson.parse(c.config).asJsObject).toOption.exists(GoogleSheetsConnectorRules.isOAuth2) =>
          Future.successful(Left(ServiceError.BadRequest("This connector has no credential to rotate: its token comes from the owner's Google grant")))
        // HEL-595: this type has its own checked write; no Connector of it reaches the rotation below.
        case Some(c) if SignInConnectorOps.isStored(c) =>
          if (c.isPending) Future.successful(Left(ServiceError.BadRequest(PendingRotationMessage)))
          else
            signIn.rotate(c, newCredentialPlaintext, newBaseUrl, expectedBaseUrl, newClientCredentials, newAuthorizationCode, expectedTokenUrl, user)
              .flatMap { written =>
                if (written.isRight) forgetSignIn(id)
                withDependents(written)
              }
        case Some(_) if newClientCredentials.isDefined || newAuthorizationCode.isDefined || expectedTokenUrl.isDefined =>
          Future.successful(Left(ServiceError.BadRequest(
            if (newAuthorizationCode.isDefined) s"authorizationCode is accepted only for a '${AuthorizationCodeRules.AuthType}' connector"
            else s"clientCredentials and expectedTokenUrl are accepted only for a '${ClientCredentialsRules.AuthType}' connector")))
        // HEL-2274: a credential is only bound when the request says which address it is for. A pending Connector goes on to its own
        // refusal below.
        case Some(existing) if !existing.isPending && newBaseUrl.isEmpty && expectedBaseUrl.isEmpty =>
          Future.successful(Left(ServiceError.BadRequest(
            "Say which address this credential is for: reload the page and try again, or send expectedBaseUrl with the connector's base URL"
          )))
        case Some(existing) =>
          val baseUrl = newBaseUrl.map(_.trim)
          val checked = baseUrl.fold[Either[String, Unit]](Right(()))(url =>
            if (url.isEmpty) Left("baseUrl must not be empty") else checkCreateTimeEgress(url)
          )
          checked match {
            case Left(err) => Future.successful(Left(ServiceError.BadRequest(err)))
            case Right(()) => rotateChecked(id, newCredentialPlaintext, user, baseUrl, expectedBaseUrl.getOrElse(existing.baseUrl))
          }
      }

  private def rotateChecked(
      id: ConnectorId,
      newCredentialPlaintext: String,
      user: AuthenticatedUser,
      newBaseUrl: Option[String],
      checkedBaseUrl: String
  ): Future[Either[ServiceError, (Connector, Int)]] =
    connectorRepo
      .rotateCredential(
        id                     = id,
        newCredentialPlaintext = newCredentialPlaintext,
        credentialName         = "Connector credential (rotated)",
        user                   = user,
        newBaseUrl             = newBaseUrl,
        expectedBaseUrl        = Some(checkedBaseUrl)
      )
      .flatMap {
        case Right(connector)                => dependentCount(id).map(n => Right((connector, n)))
        case Left(ConnectorRotationNotFound) => Future.successful(Left(ServiceError.NotFound("Connector not found")))
        // HEL-955 design.md D4a: rotation refuses a pending Connector -- named 400-class error
        // directing the caller to the completion path (rotation is not completion).
        case Left(ConnectorRotationPending) =>
          Future.successful(Left(ServiceError.BadRequest(PendingRotationMessage)))
        case Left(ConnectorRotationRowChanged) =>
          Future.successful(Left(ServiceError.Conflict("This connector changed while you were editing it: reload and try again")))
        case Left(ConnectorRotationByToken) => Future.successful(Left(ServiceError.Forbidden(TokenCannotMove)))
      }

  private def withDependents(written: Either[ServiceError, Connector]): Future[Either[ServiceError, (Connector, Int)]] =
    written match {
      case Left(refusal)    => Future.successful(Left(refusal))
      case Right(connector) => dependentCount(connector.id).map(n => Right((connector, n)))
    }

  def delete(id: ConnectorId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    connectorRepo.delete(id, user, dependentCount).map {
      case Left(ConnectorHasDependents) =>
        Left(ServiceError.Conflict("ConnectorHasDependents: this Connector is still referenced by a dependent resource"))
      case Right(false) => Left(ServiceError.NotFound("Connector not found"))
      case Right(true)  =>
        forgetSignIn(id)
        Right(())
    }

  /** HEL-879 cycle-3 fix: create/update-time egress check, deliberately LESS strict than
   *  fetch-time (`RestApiConnectorDriver`'s guarded issuers, which still fail closed on an
   *  unresolvable host -- untouched by this method). Neither `specs/connectors/connector-
   *  management/spec.md` nor ticket AC1 requires refusing a host that simply does not resolve
   *  right now -- only one resolving to loopback/link-local/private address space. Refusing an
   *  unresolvable host at write time made Connector creation depend on live DNS for a
   *  not-yet-provisioned internal host or a flaky resolver, which is not a security property
   *  this ticket asked for. `EgressCheck.Unresolvable` is therefore treated as acceptable here;
   *  `EgressCheck.Disallowed` (resolves to a disallowed address) and `EgressCheck.Invalid` (bad
   *  scheme / missing host / unparseable URL) are still refused, exactly as before. The
   *  authoritative guard remains the fetch-time one -- see design.md Decision 4: this write-time
   *  check was already documented as non-authoritative. */
  private def checkCreateTimeEgress(baseUrl: String): Either[String, Unit] =
    ContentSourceSupport.checkEgress(baseUrl, resolveHost, isBlocked) match {
      case EgressCheck.Allowed(_)      => Right(())
      case EgressCheck.Unresolvable(_) => Right(())
      case EgressCheck.Invalid(msg)    => Left(msg)
      case EgressCheck.Disallowed(msg) => Left(msg)
    }

  /** Strips any client-supplied `implicit` key from `config` and sets the server-owned value
   *  explicitly (design.md Decision 1a revised, CR5) -- the ONE place both `create`/`update`
   *  funnel through, so the two call sites can never drift on how this is enforced. */
  private def withServerOwnedImplicit(config: JsObject, implicitFlag: Boolean): String =
    JsObject(config.fields - "implicit" + ("implicit" -> JsBoolean(implicitFlag))).compactPrint
}
