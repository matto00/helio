package com.helio.domain

import com.helio.domain.model.{Connector, EphemeralRestConfig, InferredSchema, RestApiConfig, UserId}
import com.helio.testsupport.TestSchemaUnits

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2215 (specs only): the REST driver's REQUIRED-unit inference methods without their `SchemaUnit`, for specs about the fetch rather
 *  than the unit; see `com.helio.services.sources`'s package object. */
package object connectors {

  implicit class RestApiConnectorDriverNoUnit(private val d: connectors.RestApiConnectorDriver) extends AnyVal {
    def inferSchemaEphemeral(config: EphemeralRestConfig, caller: Option[UserId] = None): Future[Either[String, InferredSchema]] =
      d.inferSchemaEphemeral(config, TestSchemaUnits.unit(), caller)
    def inferSchemaForConnector(config: RestApiConfig, connector: Connector, credentialValue: String)(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
      d.inferSchemaForConnector(config, connector, credentialValue, TestSchemaUnits.unit())
    def inferSchemaForResolvedConnector(config: RestApiConfig, connector: Connector)(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
      d.inferSchemaForResolvedConnector(config, connector, TestSchemaUnits.unit())
  }
}
