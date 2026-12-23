package com.helio.domain.connectors

import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.domain.model.{InferredSchema, RestApiConfig}
import com.helio.domain.engine.SchemaCharge

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2215 D3: the REST driver's inference tails, charged to the request's [[SchemaUnit]]. Split out of `RestApiConnectorDriver` (file length). */
private[connectors] object RestSchemaInference {

  /** Opens the unit (its up-front claim: the request's only waiting acquisition) before `read` issues the upstream request. */
  def opened[A](unit: SchemaUnit)(read: => Future[Either[String, A]])(implicit ec: ExecutionContext): Future[Either[String, A]] =
    unit.open().flatMap {
      case Left(busy) => Future.successful(Left(busy))
      case Right(_)   => read
    }

  /** Page one's rows to a schema. A configured source's page one is not its size, so `observedRowCount` is withheld (HEL-1013 D8) and the paging
   *  notice is only ever raised for an unconfigured response. */
  def fromPage(config: RestApiConfig, page: PageResponse, charge: SchemaCharge): Either[String, InferredSchema] =
    RestRootSelector.read(page.json, config).flatMap { read =>
      SchemaInferenceEngine.inferSchemaFromRows(read.rows, charge).map(_.copy(
        observedRowCount = if (config.pagination.isDefined) None else Some(read.available),
        looksPaged       = config.pagination.isEmpty && RestPagination.looksPaged(page.headers, page.json)
      ))
    }

  /** The principal a driver-owned unit is opened for. */
  def principalOf(context: ConnectorResolveContext): String = context match {
    case ConnectorResolveContext.Owned(user) => user.id.value
    case ConnectorResolveContext.Internal    => "internal"
  }
}
