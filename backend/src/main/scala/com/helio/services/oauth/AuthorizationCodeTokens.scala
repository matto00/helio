package com.helio.services.oauth

import com.helio.domain.connectors.{AuthorizationCodeSettings, AuthorizationCodeTokenSource, ClientCredentialsTokenSource, ConnectorAuthShape, IssuedToken, OAuthTokenMessages, SignInBinding, SignInRefusal}
import com.helio.domain.model.{AuthenticatedUser, Connector, ConnectorId}
import com.helio.infrastructure.persistence.sources.{ConnectorGrant, ConnectorOAuthRepository, ConnectorRepository, PreparedSignInTokens, TokenTimes}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory

import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-2275 D6: the access token of a Connector owner's sign-in. Tokens are read from the database for each read and kept nowhere. One
 *  renewal at a time, across instances: a database lease held from before the call to the token URL until the new tokens are written
 *  (HEL-2257 D5's algorithm). Nothing holds a database connection during that call. A read stops waiting for another's renewal after
 *  `waitFor`; a renewal that was sent always runs on to its store. */
final class AuthorizationCodeTokens(
    grants: ConnectorOAuthRepository,
    connectors: ConnectorRepository,
    client: OAuthTokenClient,
    pollEvery: FiniteDuration = 250.millis,
    waitFor: FiniteDuration = 10.seconds
)(implicit system: ActorSystem[_])
    extends AuthorizationCodeTokenSource {

  import AuthorizationCodeTokens._

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(classOf[AuthorizationCodeTokens])

  private type Issued = Future[Either[String, IssuedToken]]

  /** One read: the Connector as it was read, and how to decrypt its client secret. */
  private final case class Read(connector: Connector, settings: AuthorizationCodeSettings, secret: () => Future[Either[String, String]], deadline: Deadline) {
    def id: ConnectorId = connector.id
    def owner           = connector.ownerId
  }

  def token(connector: Connector, settings: AuthorizationCodeSettings, secret: () => Future[Either[String, String]]): Issued =
    obtain(Read(connector, settings, secret, waitFor.fromNow), None)

  private def fail(message: String): Issued = Future.successful(Left(message))

  /** `waiting` is the lease this read saw another holder keep, and the token generation at that moment. */
  private def obtain(read: Read, waiting: Option[(UUID, UUID)]): Issued =
    grants.find(read.owner, read.id).flatMap {
      case None                                                                                => fail(OAuthTokenMessages.NotSignedIn)
      case Some(grant) if grant.boundTo != SignInBinding.of(read.settings, read.connector.baseUrl) => mismatched(read)
      case Some(grant) =>
        grant.accessCredentialId match {
          case None => fail(OAuthTokenMessages.SignInLost)
          case Some(access) =>
            waiting match {
              // The renewal waited on succeeded (or the sign-in was replaced): its token is used as it is.
              case Some((_, before)) if before != grant.generation => use(read, grant, access, waiting, fromCache = false)
              // The lease waited on was cleared with no new token: that renewal failed, and this read does not send another.
              case Some(_) if grant.leaseId.isEmpty => fail(OAuthTokenMessages.Unavailable)
              case _ if !grant.renewalDue => use(read, grant, access, waiting, fromCache = waiting.isEmpty)
              case _ if grant.refreshCredentialId.isEmpty =>
                if (grant.expired) fail(OAuthTokenMessages.SignInLost) else use(read, grant, access, waiting, fromCache = true)
              case _ => renew(read, grant, waiting)
            }
        }
    }

  /** The grant was made for other settings than the row in hand. A row that has changed since says a re-key happened meanwhile; the same
   *  row says the grant is from other settings (an old instance moved the Connector during a deploy). */
  private def mismatched(read: Read): Issued =
    connectors.findByIdOwned(read.id, AuthenticatedUser(read.owner)).flatMap {
      case Some(now) if now.baseUrl == read.connector.baseUrl && ConnectorAuthShape.parse(now.config).signInSettings.contains(read.settings) =>
        fail(OAuthTokenMessages.SignInLost)
      case _ => fail(OAuthTokenMessages.ChangedWhileRead)
    }

  private def later(read: Read, waiting: Option[(UUID, UUID)]): Issued =
    if (read.deadline.isOverdue()) fail(OAuthTokenMessages.Unavailable)
    else pattern.after(pollEvery)(obtain(read, waiting))(system)

  private def use(read: Read, grant: ConnectorGrant, access: UUID, waiting: Option[(UUID, UUID)], fromCache: Boolean): Issued =
    grants.readToken(read.owner, access).flatMap {
      // The row vanished between reading the grant and decrypting it: the grant changed.
      case None => later(read, waiting)
      case Some(token) =>
        grant.refreshCredentialId.fold(Future.successful(Option.empty[String]))(grants.readToken(read.owner, _)).flatMap { refresh =>
          read.secret().map(_.map(secret =>
            IssuedToken(token, fromCache, redaction(read.settings, secret, token +: refresh.toVector), Some(grant.generation), grant.refused)))
        }
    }

  private def renew(read: Read, grant: ConnectorGrant, waiting: Option[(UUID, UUID)]): Issued =
    if (grant.leaseLive) later(read, grant.leaseId.map(_ -> grant.generation))
    else {
      val lease = UUID.randomUUID()
      grants.claimRefresh(read.owner, read.id, grant.generation, lease).flatMap {
        case false => later(read, waiting)
        case true  => hold(read, grant.generation, lease)
      }
    }

  /** The lease holder. */
  private def hold(read: Read, generation: UUID, lease: UUID): Issued = {
    def release[A](result: A): Future[A] = grants.releaseRefresh(read.owner, read.id, lease).map(_ => result)
    val held: Issued = grants.find(read.owner, read.id).flatMap {
      case Some(grant) if grant.generation == generation && grant.refreshCredentialId.isDefined =>
        grants.readToken(read.owner, grant.refreshCredentialId.get).flatMap {
          case None => release(()).flatMap(_ => later(read, None))
          case Some(refreshToken) =>
            read.secret().flatMap {
              case Left(err)     => release(Left(err))
              case Right(secret) => send(read, generation, secret, refreshToken).flatMap {
                  case Sent.Issued(token) => Future.successful(Right(token))
                  case Sent.Failed(message) => release(Left(message))
                  // Removed or replaced meanwhile: the answer is dropped and the grant is read again.
                  case Sent.Overtaken => release(()).flatMap(_ => obtain(read, None))
                }
            }
        }
      case _ => release(()).flatMap(_ => obtain(read, None))
    }
    held.recoverWith { case NonFatal(e) =>
      log.warn("Sign-in token renewal failed ({})", e.getClass.getName)
      release(Left(OAuthTokenMessages.Unavailable)).recover { case NonFatal(_) => Left(OAuthTokenMessages.Unavailable) }
    }
  }

  private def send(read: Read, generation: UUID, secret: String, refreshToken: String): Future[Sent] = {
    // Life counts from before the request is sent.
    val asked = System.nanoTime()
    client.refresh(read.id.value, read.settings, secret, refreshToken).flatMap {
      case Left(SignInTokenFailure.Failed(message)) => Future.successful(Sent.Failed(message))
      case Left(SignInTokenFailure.Ended) =>
        grants.endSignIn(read.owner, read.id, generation).map(ended => if (ended) Sent.Failed(OAuthTokenMessages.SignInLost) else Sent.Overtaken)
      case Right(tokens) =>
        // A reply with no refresh token keeps the old one, stored again as a new row.
        val next = tokens.refreshToken.getOrElse(refreshToken)
        grants.prepare(read.owner, tokens.accessToken, Some(next)).fold(Future.failed, { prepared =>
          val times = timesOf(tokens.lifetime, (System.nanoTime() - asked).nanos)
          store(read, generation, prepared, times, StoreAttempts).map {
            case true =>
              Sent.Issued(IssuedToken(tokens.accessToken, fromCache = false,
                redaction(read.settings, secret, Vector(tokens.accessToken, next, refreshToken)), Some(prepared.generation)))
            case false => Sent.Overtaken
          }
        })
    }
  }

  private def store(read: Read, generation: UUID, tokens: PreparedSignInTokens, times: TokenTimes, attempts: Int): Future[Boolean] =
    grants.storeRefreshed(read.owner, read.id, generation, tokens, times).recoverWith { case NonFatal(e) if attempts > 1 =>
      log.warn("Renewed sign-in tokens could not be stored ({}); trying again", e.getClass.getName)
      store(read, generation, tokens, times, attempts - 1)
    }

  def refused(connector: Connector, token: IssuedToken, repeated: Boolean): Future[SignInRefusal] = {
    val again = SignInRefusal(repeat = true, Some(OAuthTokenMessages.RefusedByApi))
    def ended(message: String) = Future.successful(SignInRefusal(repeat = false, Some(message)))
    val answer = token.generation.fold(ended(OAuthTokenMessages.RefusedByApi)) { sent =>
      def keep = grants.markRefused(connector.ownerId, connector.id, sent, refused = true)
        .map(_ => SignInRefusal(repeat = false, Some(OAuthTokenMessages.RefusedByApi)))
      grants.find(connector.ownerId, connector.id).flatMap {
        case None                                        => ended(OAuthTokenMessages.NotSignedIn)
        case Some(grant) if grant.accessCredentialId.isEmpty => ended(OAuthTokenMessages.SignInLost)
        // Renewed or waited for by this read, or the repeat's own token: another renewal would be refused too.
        case Some(_) if !token.fromCache || repeated     => keep
        case Some(grant) if grant.generation != sent     => Future.successful(again)
        case Some(grant) if grant.refreshCredentialId.isDefined && grant.renewalDue => Future.successful(again)
        case Some(grant) if grant.refreshCredentialId.isDefined =>
          grants.expireAfterRefusal(connector.ownerId, connector.id, sent).flatMap {
            case true => Future.successful(again)
            // Another refused read got there first (then its renewal is joined), or this grant was renewed for a 401 lately.
            case false =>
              grants.find(connector.ownerId, connector.id).flatMap {
                case Some(now) if now.generation != sent || now.renewalDue => Future.successful(again)
                case _                                                     => keep
              }
          }
        case Some(_) => keep
      }
    }
    answer.recover { case NonFatal(e) =>
      log.warn("A refused sign-in token could not be recorded ({})", e.getClass.getName)
      SignInRefusal(repeat = false, Some(OAuthTokenMessages.RefusedByApi))
    }
  }

  def succeeded(connector: Connector, token: IssuedToken): Future[Unit] =
    token.generation.fold(Future.successful(()))(grants.markRefused(connector.ownerId, connector.id, _, refused = false))
      .recover { case NonFatal(e) => log.warn("A sign-in refusal could not be cleared ({})", e.getClass.getName) }
}

object AuthorizationCodeTokens {

  private val StoreAttempts = 3

  private sealed trait Sent
  private object Sent {
    final case class Issued(token: IssuedToken) extends Sent
    final case class Failed(message: String)    extends Sent
    case object Overtaken                       extends Sent
  }

  /** What an API error text must not show: the tokens, and the client secret in the forms it travels in. */
  private def redaction(settings: AuthorizationCodeSettings, secret: String, tokens: Vector[String]): Vector[String] =
    tokens ++ Vector(secret, OAuthTokenClient.basicToken(settings.clientId, secret))

  /** When a token that lives `lifetime`, `elapsed` of it already gone, is renewed and expires: the longest one read can run before the end
   *  (or half its life, if that is shorter), so a token that starts a read outlives it. */
  def timesOf(lifetime: Option[FiniteDuration], elapsed: FiniteDuration): TokenTimes =
    lifetime.fold(TokenTimes(None, None)) { life =>
      val margin  = ClientCredentialsTokenSource.LongestRead.min(life / 2)
      def left(d: FiniteDuration) = Some((d - elapsed).toMillis / 1000.0)
      TokenTimes(left(life - margin), left(life))
    }
}
