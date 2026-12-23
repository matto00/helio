package com.helio.domain.connectors

import com.google.api.client.http.HttpResponseException
import com.google.auth.http.HttpTransportFactory
import com.google.auth.oauth2.ServiceAccountCredentials
import org.slf4j.Logger

import java.net.URI
import java.util.{List => JList}
import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.{Failure, Success, Try}

/** HEL-527, shared with HEL-564: one access token for a Google service-account key the USER supplied, for one fixed `scope`. Extracted from
 *  `BigQueryConnectorDriver` unchanged in behaviour, so BigQuery and Cloud Storage cannot drift on the rules that keep a key honest:
 *
 *  - the credentials are built from the validated [[ServiceAccountKey]] fields, never from the key file (which names its own `token_uri`), and the
 *    token endpoint is pinned to Google's constant;
 *  - nothing here consults Application Default Credentials, the default credential chain or the metadata server: the only identity that can
 *    sign the token request is the key passed in;
 *  - a failure maps to the caller's fixed `failureMessage`, by exception type, never by message; the key, token or exception text never leaves. */
final class GoogleServiceAccountToken(scope: String, failureMessage: String, log: Logger) {

  /** The credentials of `key` with `scope` and Google's token endpoint pinned. `transport` is a test seam for the token call. */
  def credentials(key: ServiceAccountKey, transport: Option[HttpTransportFactory] = None): ServiceAccountCredentials = {
    val b = ServiceAccountCredentials.newBuilder()
      .setClientEmail(key.clientEmail)
      .setPrivateKey(key.privateKey)
      .setScopes(JList.of(scope))
      .setTokenServerUri(URI.create(ServiceAccountKey.TokenUri))
    key.privateKeyId.foreach(b.setPrivateKeyId)
    key.projectId.foreach(b.setProjectId)
    transport.foreach(b.setHttpTransportFactory)
    b.build()
  }

  /** One access token. `refreshAccessToken` blocks (and retries with backoff), so it runs inside `blocking`; the caller's deadline stops waiting for it. */
  def accessToken(key: ServiceAccountKey, transport: Option[HttpTransportFactory] = None)(implicit ec: ExecutionContext): Future[Either[String, String]] =
    Future {
      blocking {
        Try(credentials(key, transport).refreshAccessToken().getTokenValue) match {
          case Success(t) if t != null && t.nonEmpty => Right(t)
          case Success(_)                            => Left(failureMessage)
          case Failure(e) =>
            log.warn(s"token exchange failed: ${e.getClass.getName}${e match { case h: HttpResponseException => s" status=${h.getStatusCode}"; case _ => "" }}")
            Left(failureMessage)
        }
      }
    }
}
