package com.helio.domain.connectors

import com.helio.domain.model.Connector
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{AttributeKey, HttpRequest}
import org.slf4j.LoggerFactory

import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-595 D4: whether the API answered 401 to a request of a read signed with an issued token or an `oauth2` (HEL-2266) one, and (HEL-2293)
 *  the last status it answered. Both ride on the request as in-memory attributes (pages built with `withUri` share them); the issuer marks
 *  them from the status alone, and no error text is parsed. */
private[connectors] object RestSignIn {

  val Key: AttributeKey[AtomicBoolean]       = AttributeKey[AtomicBoolean]("helio-sign-in-refused")
  val StatusKey: AttributeKey[AtomicInteger] = AttributeKey[AtomicInteger]("helio-sign-in-status")

  def attach(request: HttpRequest, credential: ResolvedCredential): HttpRequest =
    request.addAttribute(Key, credential.refused).addAttribute(StatusKey, credential.lastStatus)

  def mark(request: HttpRequest, status: Int): Unit = {
    request.attribute(StatusKey).foreach(_.set(status))
    if (status == 401) request.attribute(Key).foreach(_.set(true))
  }
}

/** The credential one read sends: a stored value, or a token (`issued`), with the mark its requests carry. `ownersSignIn` says the token is
 *  the Connector owner's sign-in (HEL-2275), not a client-credentials one. */
private[connectors] final case class ResolvedCredential(value: String, issued: Option[IssuedToken] = None, ownersSignIn: Boolean = false) {
  val refused: AtomicBoolean    = new AtomicBoolean(false)
  val lastStatus: AtomicInteger = new AtomicInteger(0)
  override def toString: String = "ResolvedCredential(<redacted>)"
}

/** HEL-595 D4: runs one read with a resolved credential and, when the API refused its token and another one can help, once more. HEL-2266:
 *  an `oauth2` read is never repeated here (its credential has no `issued` token; the retry of a `429` sits below this). When it fails and
 *  Google's last answer was a refusal, a `429` or a `5xx` (HEL-2331), its error is replaced by the fixed text of that status (HEL-2313), so
 *  Google's reply reaches nobody; a `401` reads as revoked access, since Helio only sends a token its own clock says is valid, and a check of
 *  the grant is then started (HEL-2293). */
private[connectors] final class RestSignInRepeat(
    clientCredentials: Option[ClientCredentialsTokenSource],
    authorizationCode: Option[AuthorizationCodeTokenSource],
    tokenSource: Option[ConnectorTokenSource]
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext

  private val log = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])

  private val NotRefused = SignInRefusal(repeat = false, None)

  /** The fixed text of Google's status, if it has one. */
  private def sheetsText(status: Int): Option[String] = status match {
    case 400                       => Some(GoogleSheetsMessages.WrongRange)
    case 401                       => Some(GoogleSheetsMessages.Reconnect)
    case 403                       => Some(GoogleSheetsMessages.NoAccess)
    case 404                       => Some(GoogleSheetsMessages.NotFound)
    case 429                       => Some(GoogleSheetsMessages.TooManyRequests)
    case s if s >= 500 && s <= 599 => Some(GoogleSheetsMessages.Unavailable)
    case _                         => None
  }

  /** `mayRepeat` says the read can still be repeated (no page completed, time left). `timeLeft`, when the read has a deadline, bounds the wait
   *  for the new token. The refusal is reported before it is decided, so an owner's sign-in records it even when nothing can be repeated. */
  def apply[A](
      connector: Connector,
      first: ResolvedCredential,
      resolve: () => Future[Either[String, ResolvedCredential]],
      mayRepeat: () => Boolean = () => true,
      timeLeft: () => Option[FiniteDuration] = () => None
  )(attempt: ResolvedCredential => Future[Either[String, A]]): Future[Either[String, A]] =
    attempt(first).flatMap { result =>
      reported(connector, first, repeated = false, result).flatMap { refusal =>
        def ended: Either[String, A] = if (result.isRight) result else refusal.message.fold(result)(Left(_))
        if (!refusal.repeat || result.isRight || !mayRepeat()) Future.successful(ended)
        else
          within(timeLeft(), resolve()).flatMap {
            case None              => Future.successful(ended)
            case Some(Left(err))   => Future.successful(Left(err))
            case Some(Right(next)) =>
              if (!mayRepeat()) Future.successful(ended)
              else
                attempt(next).flatMap { repeated =>
                  reported(connector, next, repeated = true, repeated).map(last =>
                    if (repeated.isRight) repeated else last.message.fold(repeated)(Left(_)))
                }
          }
      }
    }

  private def reported[A](connector: Connector, c: ResolvedCredential, repeated: Boolean, result: Either[String, A]): Future[SignInRefusal] =
    c.issued match {
      // HEL-2266: a Google Sheets (`oauth2`) credential has no issued token.
      case None if result.isLeft && ConnectorAuthShape.parse(connector.config).authType == "oauth2" => sheetsRefusal(connector, c)
      case None => Future.successful(NotRefused)
      case Some(token) if c.ownersSignIn =>
        authorizationCode.fold(Future.successful(NotRefused)) { source =>
          if (c.refused.get) source.refused(connector, token, repeated)
          else if (result.isRight && token.wasRefused) source.succeeded(connector, token).map(_ => NotRefused)
          else Future.successful(NotRefused)
        }
      // A token fetched by this read is never repeated: a new one would be refused too.
      case Some(token) if c.refused.get =>
        clientCredentials.foreach(_.refused(connector, token))
        Future.successful(SignInRefusal(repeat = token.fromCache && !repeated, None))
      case Some(_) => Future.successful(NotRefused)
    }

  private def sheetsRefusal(connector: Connector, c: ResolvedCredential): Future[SignInRefusal] = {
    val status = c.lastStatus.get
    sheetsText(status).fold(Future.successful(NotRefused)) { message =>
      log.warn("Google Sheets refused a read: connector={} status={}", connector.id.value, status.toString)
      if (status == 401) checkGrant(connector, c.value)
      Future.successful(SignInRefusal(repeat = false, Some(message)))
    }
  }

  /** Starts the check and leaves it: the read runs inside its permit, slot and rows claim, so a wait here would hold up other sources. */
  private def checkGrant(connector: Connector, token: String): Unit = {
    Future
      .delegate(tokenSource.fold(Future.unit)(_.refused(connector.ownerId, GoogleSheetsApi.Provider, token)))
      .failed
      .foreach(e => log.warn("Google Sheets connector token check failed ({})", e.getClass.getName))
  }

  private def within[A](limit: Option[FiniteDuration], future: Future[A]): Future[Option[A]] = limit match {
    case None => future.map(Some(_))
    case Some(time) =>
      val result = Promise[Option[A]]()
      val timer  = system.classicSystem.scheduler.scheduleOnce(time.max(Duration.Zero)) { result.trySuccess(None); () }
      future.onComplete { outcome => timer.cancel(); result.tryComplete(outcome.map(Some(_))) }
      result.future
  }
}
