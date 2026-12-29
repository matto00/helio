package com.helio.services.sources

import com.helio.api.protocols.sources.UpdateConnectorRequest
import com.helio.domain.connectors.{AuthorizationCodeRules, AuthorizationCodeSettings, ClientCredentialsRules, ClientCredentialsSettings, ConnectorAuthShape, ConnectorAuthType, ConnectorBrand, ConnectorHeaders, SecretDestination, SignInRules, SignInSettings}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, ConnectorSignInWrites, SignInMoveByToken, SignInRowChanged, SignInRowNotFound, SignInState, SignInWriteRefusal}
import com.helio.services.ServiceError
import com.helio.services.auth.AuthRefusal
import spray.json._

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** HEL-595 and HEL-2275: the rules of a Connector that signs in at a token URL (`oauth2_client_credentials`,
 *  `oauth2_authorization_code`) for create, update and re-keying. The client secret goes to the token URL and the token it buys to the
 *  base URL (and a consent starts at the authorization URL), so none of them changes without the secret being given again. `egress` is the
 *  service's write-time egress check of the addresses the server calls; `signInAvailable` is false on a server without its public
 *  addresses, where no authorization-code Connector is created. */
private[sources] final class SignInConnectorOps(
    connectorRepo: ConnectorRepository,
    brands: Vector[ConnectorBrand],
    allowedSchemes: Set[String],
    egress: String => Either[String, Unit],
    signInAvailable: Boolean
)(implicit ec: ExecutionContext) {

  import SignInConnectorOps._

  private def refused[A](message: String): Future[Either[ServiceError, A]] = Future.successful(Left(ServiceError.BadRequest(message)))

  /** The config to store for a create whose config [[SignInRules.concerns]]. */
  def checkCreate(kind: String, baseUrl: String, config: JsObject, credential: String): Either[ServiceError, JsObject] =
    if (AuthorizationCodeRules.isAuthorizationCode(config) && !signInAvailable) Left(ServiceError.AuthRefused(AuthRefusal.SignInUnavailable))
    else (for {
      valid <- SignInRules.validate(kind, baseUrl, config, allowedSchemes)
      _     <- Either.cond(credential.trim.nonEmpty, (), "credential is required")
      _     <- egress(valid.settings.tokenUrl)
    } yield valid.config).left.map(ServiceError.BadRequest(_))

  def handlesPatch(existing: Connector, req: UpdateConnectorRequest): Boolean =
    isStored(existing) || req.config.exists { case o: JsObject => SignInRules.concerns(o); case _ => false }

  def patch(existing: Connector, req: UpdateConnectorRequest, user: AuthenticatedUser): Future[Either[ServiceError, Connector]] = {
    val name    = req.name.map(_.trim)
    val baseUrl = req.baseUrl.map(_.trim)
    val shape   = ConnectorAuthShape.parse(existing.config)
    val planned =
      if (name.exists(_.isEmpty)) Left("name must not be empty")
      else if (baseUrl.exists(_.isEmpty)) Left("baseUrl must not be empty")
      else if (isStored(existing) && baseUrl.exists(ClientCredentialsRules.hasUserInfo)) Left(ClientCredentialsRules.BaseUrlUserInfo)
      else if (!isStored(existing)) Left(s"The authType of a connector cannot be changed to '${requestedSignInType(req)}': create a new connector")
      else plan(existing, shape, req.config, baseUrl).flatMap(p => baseUrl.fold[Either[String, Unit]](Right(()))(egress).map(_ => p))

    // A token may not move any address. A change to `none` is not such a move: the secret goes with it, as for every other type.
    val movesByToken = user.tokenId.isDefined && isStored(existing) && !existing.isPending && !req.config.exists(namesNone) && (
      baseUrl.exists(next => next.nonEmpty && ConnectorSignInWrites.movesOrigin(existing.baseUrl, next)) ||
        req.config.exists(movesABlockAddress(shape, _)))

    planned match {
      case _ if movesByToken && !name.exists(_.isEmpty) => Future.successful(Left(MovedByToken))
      case Left(message) => refused(message)
      case Right(change) =>
        val expected = SignInState(shape.authType, shape.signInSettings, existing.baseUrl, existing.isPending)
        connectorRepo.signInWrites
          .patch(existing.id, name, baseUrl, change.config, Instant.now(), expected, change.retire, user)
          .map(_.left.map(refusal))
    }
  }

  private def plan(existing: Connector, shape: ConnectorAuthShape, requested: Option[JsValue], baseUrl: Option[String]): Either[String, Change] = {
    val movesOrigin = baseUrl.exists(next => next != existing.baseUrl && !SecretDestination.sameOrigin(existing.baseUrl, next))
    val needsSecret =
      if (existing.isPending) PendingMessage
      else if (shape.authType == AuthorizationCodeRules.AuthType) NeedsSecretCodeMessage
      else NeedsSecretMessage
    requested match {
      case None => Either.cond(!movesOrigin, Change(None, retire = false), needsSecret)
      case Some(config: JsObject) =>
        config.fields.get("authType") match {
          case Some(JsString(t)) if t == ConnectorAuthType.NoAuth.wire =>
            // The one change of type: the secret and the settings go with it, so the base URL may move in the same request.
            if (existing.isPending) Left(PendingMessage)
            else BlockKeys.find(config.fields.contains)
              .map(key => s"config.$key is not accepted with authType 'none'")
              .toLeft(())
              .flatMap(_ => normalised(existing, shape, config)).map(c => Change(Some(stored(c, shape.`implicit`)), retire = true))
          case Some(JsString(t)) if t == shape.authType =>
            val withBlock = shape.signInSettings match {
              case Some(held) if !config.fields.contains(held.configKey) => JsObject(config.fields + (held.configKey -> held.toJson))
              case _                                                     => config
            }
            for {
              headed <- normalised(existing, shape, withBlock)
              valid  <- SignInRules.validate(existing.kind, baseUrl.getOrElse(existing.baseUrl), headed, allowedSchemes).left
                          .map(error => if (movesOrigin) needsSecret else error)
              _      <- Either.cond(!movesOrigin && shape.signInSettings.contains(valid.settings), (), needsSecret)
            } yield Change(Some(stored(valid.config, shape.`implicit`)), retire = false)
          case Some(JsString(_)) =>
            Left(if (existing.isPending) PendingMessage else s"authType can only be changed to 'none' on a '${shape.authType}' connector")
          case _ => Left("config.authType is required and must be a string")
        }
      case Some(_) => Left("config must be an object")
    }
  }

  /** The replacement config as every update normalises it: headers validated, the stored brand kept when the request omits it. */
  private def normalised(existing: Connector, shape: ConnectorAuthShape, config: JsObject): Either[String, JsObject] =
    ConnectorHeaders.validate(config)
      .map(v => if (v.fields.contains("brand")) v else JsObject(v.fields ++ shape.brand.map("brand" -> JsString(_))))
      .flatMap(ConnectorBrandRules(existing.kind, _, brands))

  private def stored(config: JsObject, implicitFlag: Boolean): String =
    JsObject(config.fields + ("implicit" -> JsBoolean(implicitFlag))).compactPrint

  /** Re-keying: a new secret, and with it a new base URL and settings when given, both validated as at create. The request says which
   *  addresses the secret is for: the base URL and the token URL are each named by a new value or by the stored one the caller saw. */
  def rotate(
      existing: Connector,
      secret: String,
      newBaseUrl: Option[String],
      expectedBaseUrl: Option[String],
      newClientCredentials: Option[JsValue],
      newAuthorizationCode: Option[JsValue],
      expectedTokenUrl: Option[String],
      user: AuthenticatedUser
  ): Future[Either[ServiceError, Connector]] = {
    val shape   = ConnectorAuthShape.parse(existing.config)
    val baseUrl = newBaseUrl.map(_.trim)
    val current = StoredJson.parse(existing.config).asJsObject
    val code    = shape.authType == AuthorizationCodeRules.AuthType
    val (newBlock, foreign) =
      if (code) (newAuthorizationCode, newClientCredentials) else (newClientCredentials, newAuthorizationCode)
    val key    = if (code) AuthorizationCodeSettings.ConfigKey else "clientCredentials"
    val merged = newBlock.fold(current)(block => JsObject(current.fields + (key -> block)))
    val checked = for {
      _     <- Either.cond(foreign.isEmpty, (), s"Send the new settings as $key for a '${shape.authType}' connector")
      _     <- Either.cond(newBaseUrl.isDefined || expectedBaseUrl.isDefined, (), SayWhichBaseUrl)
      _     <- Either.cond(newBlock.isDefined || expectedTokenUrl.isDefined, (), SayWhichTokenUrl)
      valid <- SignInRules.validate(existing.kind, baseUrl.getOrElse(existing.baseUrl), merged, allowedSchemes)
      _     <- baseUrl.fold[Either[String, Unit]](Right(()))(egress)
      _     <- newBlock.fold[Either[String, Unit]](Right(()))(_ => egress(valid.settings.tokenUrl))
    } yield valid.settings

    checked match {
      case Left(message) => refused(message)
      case Right(settings) =>
        // What the locked row must still be: the addresses the caller saw, or else those the request was checked against.
        val seen     = shape.signInSettings.map(held => expectedTokenUrl.fold(held)(withTokenUrl(held, _)))
        val expected = SignInState(shape.authType, seen, expectedBaseUrl.getOrElse(existing.baseUrl), pending = false)
        connectorRepo.signInWrites
          .rekey(existing.id, secret, baseUrl, newBlock.map(_ => settings), expected, user)
          .map(_.left.map(refusal))
    }
  }

  private def withTokenUrl(settings: SignInSettings, url: String): SignInSettings = settings match {
    case s: ClientCredentialsSettings => s.copy(tokenUrl = url)
    case s: AuthorizationCodeSettings => s.copy(tokenUrl = url)
    case other                        => other
  }

  private def refusal(r: SignInWriteRefusal): ServiceError = r match {
    case SignInRowNotFound => ServiceError.NotFound("Connector not found")
    case SignInRowChanged  => ServiceError.Conflict(ChangedMessage)
    case SignInMoveByToken => MovedByToken
  }

  private def namesNone(config: JsValue): Boolean = config match {
    case o: JsObject => o.fields.get("authType").contains(JsString(ConnectorAuthType.NoAuth.wire))
    case _           => false
  }

  private def requestedSignInType(req: UpdateConnectorRequest): String =
    req.config.collect { case o: JsObject if AuthorizationCodeRules.concerns(o) => AuthorizationCodeRules.AuthType }
      .getOrElse(ClientCredentialsRules.AuthType)

  /** True when the request's block names an address on another origin than the stored one of the same name. */
  private def movesABlockAddress(shape: ConnectorAuthShape, config: JsValue): Boolean =
    shape.signInSettings.exists { held =>
      val stored = held.toJson.fields
      config match {
        case o: JsObject =>
          o.fields.get(held.configKey).collect { case b: JsObject => b.fields }.exists { next =>
            Vector("authorizationUrl", "tokenUrl").exists(key => (stored.get(key), next.get(key)) match {
              case (Some(JsString(now)), Some(JsString(url))) => ConnectorSignInWrites.movesOrigin(now, url.trim)
              case _                                          => false
            })
          }
        case _ => false
      }
    }
}

private[sources] object SignInConnectorOps {

  private final case class Change(config: Option[String], retire: Boolean)

  private val BlockKeys = Vector("clientCredentials", AuthorizationCodeSettings.ConfigKey)

  private def needsSecretFor(what: String): String =
    s"Changing $what, other sign-in settings or the base URL's origin needs the client secret: " +
      "use PUT /api/connectors/:id/credential with the new settings and the secret"

  val NeedsSecretMessage: String = needsSecretFor("the token URL, client ID")

  val NeedsSecretCodeMessage: String = needsSecretFor("the authorization URL, token URL, client ID")

  val PendingMessage: String = "A pending connector's sign-in settings cannot be changed: delete it and create another"

  val ChangedMessage: String = "This connector changed while you were editing it: reload and try again"

  val TokenCannotMove: String = "Moving a connector that has a credential to another address needs a signed-in session, not an access token"

  /** Reached only from a PATCH or a rotation of the caller's own Connector, after an owner-scoped read. */
  val MovedByToken: ServiceError = ServiceError.Forbidden(TokenCannotMove)

  private val SayWhichBaseUrl =
    "Say which address this credential is for: reload the page and try again, or send expectedBaseUrl with the connector's base URL"

  private val SayWhichTokenUrl =
    "Say which token URL this client secret is for: reload the page and try again, or send expectedTokenUrl with the connector's token URL"

  def isStored(connector: Connector): Boolean = SignInRules.isSignInType(ConnectorAuthShape.parse(connector.config).authType)
}
