package com.helio.domain.connectors

import com.helio.domain.model.{InferredSchema, SqlSource, SqlSourceConfig}
import spray.json.JsValue

import java.net.InetAddress
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-2256: the one place the deadline specs hand a short limit to an entry point. */
object SqlDeadlineSeam {
  type Resolve = String => Try[Array[InetAddress]]
  type Rows    = Either[String, Seq[Map[String, JsValue]]]

  val admit: (String, InetAddress) => Boolean = (_, _) => false

  def caps(limit: FiniteDuration): SqlReadCaps = SqlReadCaps.default.copy(connectLimit = limit)

  def read(config: SqlSourceConfig, limit: FiniteDuration, resolve: Resolve, claim: SqlRowsClaim)(implicit ec: ExecutionContext): Future[Rows] =
    SqlConnectorDriver.execute(config, 10, resolve, admit, caps = caps(limit), claim = claim)

  def test(config: SqlSourceConfig, limit: FiniteDuration, resolve: Resolve)(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    SqlConnectorDriver.testConnection(config, ConnectorResolveContext.Internal, resolve, admit, caps(limit))

  /** Schema inference takes no limits, so each task of its context runs under a deadline of `limit`, which `connect` then uses. */
  def infer(config: SqlSourceConfig, limit: FiniteDuration, resolve: Resolve, claim: SqlRowsClaim)(implicit
      ec: ExecutionContext
  ): Future[Either[String, InferredSchema]] = {
    val limited = ExecutionContext.fromExecutor(task => ec.execute(() => SqlConnectDeadline.run(SqlConnectDeadline(limit))(task.run())))
    SqlConnectorDriver.inferSchema(config, ConnectorResolveContext.Internal, resolve, admit, claim)(limited)
  }

  def pooled(source: SqlSource, limit: FiniteDuration, resolve: Resolve, registry: SqlPoolRegistry, claim: SqlRowsClaim)(implicit
      ec: ExecutionContext
  ): Future[Rows] =
    SqlConnectorDriver.executePooled(source, 10, resolve, admit, registry, caps = caps(limit), claim = claim)
}
