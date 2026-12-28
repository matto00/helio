package com.helio.domain.connectors

import com.helio.domain.model.Connector
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{AttributeKey, HttpRequest}

import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** HEL-595 D4: whether the API answered 401 to a request of a client-credentials or `oauth2` (HEL-2266) read. It rides on the request as an
 *  in-memory attribute (pages built with `withUri` share it); the issuer marks it, and no error text is parsed. */
private[connectors] object RestSignIn {

  val Key: AttributeKey[AtomicBoolean] = AttributeKey[AtomicBoolean]("helio-sign-in-refused")

  def attach(request: HttpRequest, refused: AtomicBoolean): HttpRequest = request.addAttribute(Key, refused)

  def mark(request: HttpRequest, status: Int): Unit =
    if (status == 401) request.attribute(Key).foreach(_.set(true))
}

/** The credential one read sends: a stored value, or a token (`issued`), with the mark its requests carry. */
private[connectors] final case class ResolvedCredential(value: String, issued: Option[IssuedToken] = None) {
  val refused: AtomicBoolean = new AtomicBoolean(false)
  override def toString: String = "ResolvedCredential(<redacted>)"
}

/** HEL-595 D4: runs one read with a resolved credential and, when the API refused a cached token, once more with a new one. HEL-2266: an
 *  `oauth2` read is never repeated (its credential has no `issued` token); when Google answered it 401, its error is replaced by the reconnect
 *  text, since Helio only sends a token its own clock says is valid. */
private[connectors] final class RestSignInRepeat(source: Option[ClientCredentialsTokenSource])(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext

  /** `mayRepeat` says the read can still be repeated (no page completed, time left). `timeLeft`, when the read has a deadline, bounds the wait
   *  for the new token. A token fetched by this read is never repeated: a new one would be refused too. */
  def apply[A](
      connector: Connector,
      first: ResolvedCredential,
      resolve: () => Future[Either[String, ResolvedCredential]],
      mayRepeat: () => Boolean = () => true,
      timeLeft: () => Option[FiniteDuration] = () => None
  )(attempt: ResolvedCredential => Future[Either[String, A]]): Future[Either[String, A]] = {
    def drop(c: ResolvedCredential): Unit = if (c.refused.get) for (s <- source; t <- c.issued) s.refused(connector, t)
    attempt(first).flatMap { result =>
      drop(first)
      if (first.refused.get && result.isLeft && ConnectorAuthShape.parse(connector.config).authType == "oauth2")
        Future.successful(Left(GoogleSheetsMessages.Reconnect))
      else if (!first.refused.get || result.isRight || !first.issued.exists(_.fromCache) || !mayRepeat()) Future.successful(result)
      else
        within(timeLeft(), resolve()).flatMap {
          case None              => Future.successful(result)
          case Some(Left(err))   => Future.successful(Left(err))
          case Some(Right(next)) =>
            if (!mayRepeat()) Future.successful(result)
            else attempt(next).map { repeated => drop(next); repeated }
        }
    }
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
