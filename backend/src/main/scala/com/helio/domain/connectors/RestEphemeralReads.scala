package com.helio.domain.connectors

import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.domain.model.{EphemeralRestConfig, InferredSchema, RestApiConfig, UserId}
import spray.json.JsValue

import scala.concurrent.Future

/** The reads of [[RestApiConnectorDriver]] that resolve no Connector: a bare URL from a create, infer or test request. Moved out of the driver
 *  unchanged. */
private[connectors] trait RestEphemeralReads { self: RestApiConnectorDriver =>

  /** `fetchOverride` (test-only hook) is reused for the ephemeral path too — adapted through a
   *  synthetic `RestApiConfig` carrying the ephemeral request's `url`/`method`/`headers` in its
   *  `endpoint`/`method`/`headers` fields — so a single test fixture stubs both the
   *  Connector-resolving and ephemeral paths uniformly, rather than needing a second override
   *  hook. Never persisted/decoded; `connectorId` here is a fixed sentinel-shaped placeholder
   *  with no meaning beyond "this call came from the ephemeral path in a test fixture". */
  def fetchEphemeral(config: EphemeralRestConfig, caller: Option[UserId] = None): Future[Either[String, JsValue]] =
    fetchOverride match {
      case Some(fn) =>
        RestApiConfig.rejectBodyOnSafeMethod(config.method, config.body) match {
          case Left(err) => Future.successful(Left(err))
          case Right(()) =>
            fn(
              RestApiConfig(
                connectorId     = "__ephemeral__",
                endpoint        = config.url,
                method          = config.method,
                headers         = config.headers,
                body            = config.body,
                bodyContentType = config.bodyContentType
              )
            )
        }
      case None =>
        RestRequestComposer.buildEphemeralRequest(config) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) =>
            withReads(issuer.defaultLimit) { reads => caller.foreach(u => reads.principal = u.value); issuer.issueAndParse(request, reads = reads) }
        }
    }

  def testConnectionEphemeral(config: EphemeralRestConfig): Future[Either[String, Unit]] =
    RestRequestComposer.buildEphemeralRequest(config) match {
      case Left(err)      => Future.successful(Left(err))
      case Right(request) => issuer.issueTest(request, config.maxResponseBytes.getOrElse(issuer.defaultLimit), deadline = connectionTestDeadline)
    }

  /** `caller` is the principal whose slots a default-limit read takes (HEL-1961 D4a): the user who asked for the bare-URL infer. */
  def inferSchemaEphemeral(config: EphemeralRestConfig, unit: SchemaUnit, caller: Option[UserId] = None): Future[Either[String, InferredSchema]] = {
    val limit = config.maxResponseBytes.getOrElse(issuer.defaultLimit)
    RestSchemaInference.opened(unit)(gated(limit) { reads =>
      caller.foreach(u => reads.principal = u.value)
      fetchEphemeralPage(config, limit, reads).map(_.flatMap(page =>
        toRowsEither(page.json, config.rootSelector)
          .flatMap(SchemaInferenceEngine.inferSchemaFromRows(_, unit.schemaCharge()))
          .map(_.copy(looksPaged = RestPagination.looksPaged(page.headers, page.json)))))
    })
  }

  /** [[fetchEphemeral]] with the response headers (the paging notice reads a `Link` header). */
  private def fetchEphemeralPage(config: EphemeralRestConfig, limit: Long, reads: ReadReservations): Future[Either[String, PageResponse]] =
    fetchOverride match {
      case Some(_) => fetchEphemeral(config, None).map(_.map(PageResponse(_, Nil)))
      case None =>
        RestRequestComposer.buildEphemeralRequest(config) match {
          case Left(err)      => Future.successful(Left(err))
          case Right(request) => issuer.issuePage(request, limit = limit, reads = reads)
        }
    }
}
