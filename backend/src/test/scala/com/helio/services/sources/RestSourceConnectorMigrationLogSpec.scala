package com.helio.services.sources

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.{ILoggingEvent, ThrowableProxyUtil}
import ch.qos.logback.core.read.ListAppender
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** The startup migration of a legacy REST config logs the source id and the exception class when the stored config cannot be decoded, and
 *  nothing the config holds: the decoding exception quotes the value it choked on, which can be a stored credential. */
class RestSourceConnectorMigrationLogSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private val Owner     = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
  private val FakeToken = "tok-HEL2203-MIGRATION-FAKE-77aa"

  // `token` should be text; an object makes spray-json's exception quote it.
  private val undecodable = s"""{"url":"https://api.example.com/v1/items","auth":{"type":"bearer","token":{"value":"$FakeToken"}}}"""
  private val decodable   = """{"url":"https://api.example.com/v1/other","method":"GET"}"""

  private def logged(event: ILoggingEvent): String =
    event.getFormattedMessage + "\n" + Option(event.getThrowableProxy).map(ThrowableProxyUtil.asString).getOrElse("")

  "RestSourceConnectorMigration.run" should {
    "log the id and exception class of an undecodable legacy config, keep the credential out of the log, and still migrate the next row" in {
      val updates = new ConcurrentLinkedQueue[(String, String)]()
      val dataSources = new DataSourceRepository(null) {
        override def findAllRestApiRawInternal(): Future[Vector[(String, UUID, String, String)]] =
          Future.successful(Vector(("bad-id", Owner, "bad", undecodable), ("good-id", Owner, "good", decodable)))
        override def updateConfigInternal(id: DataSourceId, config: String): Future[Boolean] = { updates.add((id.value, config)); Future.successful(true) }
      }
      val connectors = new ConnectorRepository(null, null) {
        override def create(ownerId: UserId, name: String, kind: String, baseUrl: String, config: String, credentialPlaintext: String, credentialName: String): Future[Connector] =
          Future.successful(Connector(ConnectorId("new-connector"), ownerId, name, DataSourceKind.RestApi, baseUrl, config, None, Instant.EPOCH, Instant.EPOCH))
      }
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      val logger = LoggerFactory.getLogger("rest-source-connector-migration-log-spec").asInstanceOf[Logger]
      logger.addAppender(appender)
      try {
        Await.result(RestSourceConnectorMigration.run(dataSources, connectors, null, logger), 30.seconds)
        val text = appender.list.asScala.map(logged).mkString("\n")
        text should include("bad-id")
        text should include("DeserializationException")
        text should not include FakeToken
        updates.asScala.map(_._1).toVector shouldBe Vector("good-id")
      } finally logger.detachAppender(appender)
    }
  }
}
