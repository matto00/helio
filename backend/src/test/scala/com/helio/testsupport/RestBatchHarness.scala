package com.helio.testsupport

import com.helio.domain.connectors.{ConnectorResolveContext, RestApiConnectorDriver}
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.engine.PipelineRowJson.Row
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, InferredSchema, RestApiConfig, RestSource, UserId}
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import org.apache.pekko.actor.typed.ActorSystem
import spray.json.JsValue

import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Try

/** HEL-2205: a REST source whose reply is a fixed JSON value, read by schema inference and by an engine load, the two paths that flatten without a route. */
final class RestBatchHarness(implicit system: ActorSystem[Nothing]) {

  private val awaitLong                     = 5.minutes
  private implicit val ec: ExecutionContext = system.executionContext

  private def driverOver(reply: JsValue) = new RestApiConnectorDriver(Some(_ => Future.successful(Right(reply))))

  private val source: RestSource = RestSource(
    id        = DataSourceId("ds-hel2205"),
    name      = "hel2205-src",
    ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
    createdAt = Instant.now(),
    updatedAt = Instant.now(),
    config    = RestApiConfig(connectorId = "c")
  )

  private val fileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  /** The schema `RestApiConnectorDriver.inferSchema` gives for this reply. */
  def inferred(reply: JsValue): Either[String, InferredSchema] =
    Await.result(driverOver(reply).inferSchema(RestApiConfig(connectorId = "c"), ConnectorResolveContext.Owned(AuthenticatedUser(UserId("u")))), awaitLong)

  /** The rows a run's engine load gives for this reply. */
  def loaded(reply: JsValue): Try[Seq[Row]] =
    Try(Await.result(new InProcessPipelineEngine(fileSystem, driverOver(reply)).loadRows(source, null), awaitLong))
}
