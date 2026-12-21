package com.helio.domain.connectors

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model._
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** A 2xx reply that is not JSON must never reach the log: the parser's exception quotes the reply, and a server can put a credential in it. */
class RestNonJsonReplyLogSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "rest-non-json-reply-log-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private val Owner     = UserId("00000000-0000-0000-0000-0000000000aa")
  private val FakeToken = "tok-HEL2203-FAKE-0d51c7"
  private val ReplyBody = s"""<html>session {token=$FakeToken} expired"""

  private var binding: Http.ServerBinding = _
  private var driver: RestApiConnectorDriver = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(
      Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(_ => Future.successful(HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, ReplyBody)))),
      10.seconds
    )
    val connector = Connector(ConnectorId("c1"), Owner, "c1", DataSourceKind.RestApi, s"http://localhost:${binding.localAddress.getPort}", """{"authType":"bearer"}""",
      Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)
    val connectorRepo = new ConnectorRepository(null, null) {
      override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] = Future.successful(Some(connector))
      override def findByIdOwned(id: ConnectorId, user: AuthenticatedUser): Future[Option[Connector]] = Future.successful(Some(connector))
    }
    val credentialRepo = new ConnectorCredentialRepository(null, null) {
      override def decryptForUse(id: ConnectorCredentialId, ownerId: UserId): Future[Option[String]] = Future.successful(Some("bearer-secret"))
    }
    val blocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    driver = new RestApiConnectorDriver(connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentialRepo), isBlocked = blocked)
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    typedSystem.terminate()
    super.afterAll()
  }

  private def logged(event: ILoggingEvent): String =
    event.getFormattedMessage + "\n" + Option(event.getThrowableProxy).map(ThrowableProxyUtil.asString).getOrElse("")

  "a 200 reply that is not JSON" should {
    "fail with the curated message and leave none of its body in any logged event" in {
      val root     = LoggerFactory.getLogger("ROOT").asInstanceOf[Logger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      root.addAppender(appender)
      try {
        val config = RestApiConfig(connectorId = "c1", endpoint = "/x")
        val read   = Await.result(driver.fetch(config, 100, ConnectorResolveContext.Internal), 30.seconds)
        read shouldBe Left("Failed to parse JSON response")
        val events = appender.list.asScala.toVector
        events.exists(_.getFormattedMessage.contains("Failed to parse JSON response")) shouldBe true
        events.map(logged).mkString("\n") should not include FakeToken
      } finally root.detachAppender(appender)
    }
  }
}
