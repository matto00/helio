package com.helio.domain.connectors

import com.helio.domain.model.Connector
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{AttributeKey, HttpRequest}

import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-595 D4: whether the API answered 401 to a request of a read signed with an issued token or an `oauth2` (HEL-2266) one. It rides on
 *  the request as an in-memory attribute (pages built with `withUri` share it); the issuer marks it, and no error text is parsed. */
private[connectors] object RestSignIn {

  val Key: AttributeKey[AtomicBoolean] = AttributeKey[AtomicBoolean]("helio-sign-in-refused")

  def attach(request: HttpRequest, refused: AtomicBoolean): HttpRequest = request.addAttribute(Key, refused)

  def mark(request: HttpRequest, status: Int): Unit =
    if (status == 401) request.attribute(Key).foreach(_.set(true))
}

/** The credential one read sends: a stored value, or a token (`issued`), with the mark its requests carry. `ownersSignIn` says the token is
 *  the Connector owner's sign-in (HEL-2275), not a client-credentials one. */
private[connectors] final case class ResolvedCredential(value: String, issued: Option[IssuedToken] = None, ownersSignIn: Boolean = false) {
  val refused: AtomicBoolean = new AtomicBoolean(false)
  override def toString: String = "ResolvedCredential(<redacted>)"
}

/** HEL-595 D4: runs one read with a resolved credential and, when the API refused its token and another one can help, once more. HEL-2266:
 *  an `oauth2` read is never repeated (its credential has no `issued` token); when Google answered it 401, its error is replaced by the
 *  reconnect text, since Helio only sends a token its own clock says is valid. */
private[connectors] final class RestSignInRepeat(
    clientCredentials: Option[ClientCredentialsTokenSource],
    authorizationCode: Option[AuthorizationCodeTokenSource]
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext

  private val NotRefused = SignInRefusal(repeat = false, None)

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
      case None if c.refused.get && result.isLeft && ConnectorAuthShape.parse(connector.config).authType == "oauth2" =>
        Future.successful(SignInRefusal(repeat = false, Some(GoogleSheetsMessages.Reconnect)))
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

  private def within[A](limit: Option[FiniteDuration], future: Future[A]): Future[Option[A]] = limit match {
    case None => future.map(Some(_))
    case Some(time) =>
      val result = Promise[Option[A]]()
      val timer  = system.classicSystem.scheduler.scheduleOnce(time.max(Duration.Zero)) { result.trySuccess(None); () }
      future.onComplete { outcome => timer.cancel(); result.tryComplete(outcome.map(Some(_))) }
      result.future
  }
}
